package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.inbound.command.RollingPaperWriteCommand
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.service.ParticipantReachability
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 롤링페이퍼 작성. 작성 경로는 주소로 나뉘지만([writeToMember]·[writeViaInvite]·[writeReply]) 저장 로직은 [finishWrite] 로 공유한다.
 *
 * 공통 순서(Risk A): ① 기간(OPEN) → ② 내용 → ③ 대상 검증(참여자는 find 만, 행을 만들지 않음) →
 * ④ 내 참여자 find, 있으면 requestKey 선조회(없으면 과거 글이 없어 건너뜀) → ⑤ 내 참여자 getOrCreate →
 * ⑥ 받는 참여자 확보 → ⑦ 저장(UNIQUE 충돌 → 409).
 * 보낸/받는 사람은 모두 **참여자 id**(회원·외부인 공통). 1차에서 작성자는 회원 토큰만(외부인 분기는 다음 이슈).
 */
@Service
@Transactional
class RollingPaperCommandService(
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
    private val externalMemberPersistencePort: ExternalMemberPersistencePort,
    private val externalMemberRefreshTokenPersistencePort: ExternalMemberRefreshTokenPersistencePort,
    private val recipientPersistencePort: RollingPaperRecipientPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val eventProperties: RollingPaperEventProperties,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** 03 받는 사람 목록에서 쓰기. 작성자·대상 모두 현재 기수 디퍼여야 한다. */
    fun writeToMember(
        senderMemberId: MemberId,
        targetMemberId: MemberId,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        content: String,
        requestKey: String,
    ): Long {
        requireOpen()
        validateContent(content)
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        if (!recipientPersistencePort.isRecipient(senderMemberId, cohortId)) {
            throw BusinessException(RollingPaperExceptionCode.NOT_CURRENT_COHORT_DEEPER)
        }
        if (!recipientPersistencePort.isRecipient(targetMemberId, cohortId)) {
            throw BusinessException(RollingPaperExceptionCode.RECEIVER_NOT_FOUND)
        }
        if (senderMemberId == targetMemberId) throw BusinessException(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED)
        return finishWrite(
            RollingPaperPrincipal.Member(senderMemberId),
            cohortId,
            replyToId = null,
            receiver = ReceiverSpec.ForMember(targetMemberId),
            stationery,
            visibility,
            content,
            requestKey,
        )
    }

    /** 초대링크(slug)로 쓰기. 로그인한 누구나(비디퍼 포함). 받는 사람 = slug 주인. */
    fun writeViaInvite(
        senderPrincipal: RollingPaperPrincipal,
        inviteSlug: String,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        content: String,
        requestKey: String,
    ): Long {
        requireOpen()
        validateContent(content)
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val owner = resolveInviteOwner(inviteSlug)
        val isSelf =
            when (senderPrincipal) {
                is RollingPaperPrincipal.Member -> owner.memberId == senderPrincipal.memberId
                is RollingPaperPrincipal.External -> owner.externalMemberId == senderPrincipal.externalMemberId
            }
        if (isSelf) throw BusinessException(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED)
        return finishWrite(
            senderPrincipal,
            cohortId,
            replyToId = null,
            receiver = ReceiverSpec.Existing(owner),
            stationery,
            visibility,
            content,
            requestKey,
        )
    }

    /** 이어서 답장. 로그인한 누구나. 받는 사람 = 원본 글을 보낸 참여자. 내가 받은(현재 기수) 글에만 답장할 수 있다. */
    fun writeReply(
        senderPrincipal: RollingPaperPrincipal,
        rollingPaperId: Long,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        content: String,
        requestKey: String,
    ): Long {
        requireOpen()
        validateContent(content)
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        // 받은 적이 없으면(참여자 행 없음) 답장 대상이 될 수 없다. find 만(행 생성 금지).
        val myParticipant =
            currentMemberResolver.find(senderPrincipal)
                ?: throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        val original =
            rollingPaperPersistencePort.findByIdOrNull(rollingPaperId)
                ?: throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        if (original.receiverId != myParticipant.id) throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        if (original.cohortId != cohortId) throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        // 원본 보낸 참여자(=답장 받을 사람). 영구 삭제로 참여자 행이 사라졌으면 null → 400-05(500 방지).
        val receiver =
            rollingPaperMemberPersistencePort.findById(original.senderId)
                ?: throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        // 받을 사람이 탈퇴·삭제면 로그인해서 볼 수 없으므로 답장을 막는다.
        if (!isReachable(receiver)) throw BusinessException(RollingPaperExceptionCode.CANNOT_REPLY)
        return finishWrite(
            senderPrincipal,
            cohortId,
            replyToId = RollingPaperId(rollingPaperId),
            receiver = ReceiverSpec.Existing(receiver),
            stationery,
            visibility,
            content,
            requestKey,
        )
    }

    /**
     * 받은 롤페 한 장 읽음(07-2 상세 진입 시 FE 가 호출). 그 한 장만 read_at = now.
     * 내 참여자 행이 없거나·글이 없거나·숨김이거나·받는 사람이 내가 아니면 404(구분하지 않음). 이미 읽었으면 덮어쓰지 않는다(멱등).
     * 내가 보낸 글은 받는 사람이 내가 아니라 404 → 보낸 글이 읽음 처리될 일이 없다.
     */
    fun markRead(
        principal: RollingPaperPrincipal,
        rollingPaperId: Long,
    ) {
        val participant =
            currentMemberResolver.find(principal)
                ?: throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)
        val paper =
            rollingPaperPersistencePort.findByIdOrNull(rollingPaperId)
                ?: throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)
        if (paper.receiverId != participant.id) {
            throw BusinessException(
                RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND,
            )
        }
        if (principal is RollingPaperPrincipal.External) {
            currentMemberResolver.requireReceiverForUpdate(paper.receiverId)
        }
        paper.markRead()
        rollingPaperPersistencePort.save(paper)
    }

    private fun finishWrite(
        senderPrincipal: RollingPaperPrincipal,
        cohortId: CohortId,
        replyToId: RollingPaperId?,
        receiver: ReceiverSpec,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        content: String,
        requestKey: String,
    ): Long {
        // ④ 내 참여자가 이미 있으면 requestKey 선조회로 정상 재요청을 걸러 DB 오류 로그를 남기지 않는다.
        //    없으면 이 회원이 보낸 글이 있을 수 없어 건너뛴다.
        val myExisting = currentMemberResolver.find(senderPrincipal)
        if (myExisting != null &&
            rollingPaperPersistencePort.existsBySenderIdAndRequestKey(myExisting.id!!.value, requestKey)
        ) {
            throw BusinessException(RollingPaperExceptionCode.DUPLICATE_REQUEST)
        }

        // ⑤ 내 참여자 확보 → ⑥ 받는 참여자 확보
        val senderParticipant = currentMemberResolver.getOrCreate(senderPrincipal)
        val receiverParticipant =
            when (receiver) {
                is ReceiverSpec.Existing -> receiver.participant
                is ReceiverSpec.ForMember -> currentMemberResolver.getOrCreate(receiver.memberId)
            }

        // ⑦ 저장. 선조회를 통과한 동시 요청은 (sender_id, request_key) UNIQUE 로 최종 차단.
        val rollingPaper =
            RollingPaper.create(
                RollingPaperWriteCommand(
                    senderId = senderParticipant.id!!,
                    receiverId = receiverParticipant.id!!,
                    cohortId = cohortId,
                    stationery = stationery,
                    visibility = visibility,
                    content = content,
                    requestKey = requestKey,
                    replyToId = replyToId,
                ),
            )
        val saved =
            try {
                rollingPaperPersistencePort.save(rollingPaper)
            } catch (_: DataIntegrityViolationException) {
                throw BusinessException(RollingPaperExceptionCode.DUPLICATE_REQUEST)
            }

        publishWritten(saved, senderPrincipal, senderParticipant, receiverParticipant)
        return saved.id!!.value
    }

    private fun publishWritten(
        saved: RollingPaper,
        senderPrincipal: RollingPaperPrincipal,
        senderParticipant: RollingPaperMember,
        receiverParticipant: RollingPaperMember,
    ) {
        eventPublisher.publishEvent(
            RollingPaperWrittenEvent(
                rollingPaperId = saved.id!!.value,
                cohortId = saved.cohortId,
                senderParticipantId = senderParticipant.id!!.value,
                receiverParticipantId = receiverParticipant.id!!.value,
                senderMemberId = senderParticipant.memberId?.value,
                receiverMemberId = receiverParticipant.memberId?.value,
                senderName =
                    when (senderPrincipal) {
                        is RollingPaperPrincipal.Member ->
                            memberQueryUseCase.getMemberById(
                                senderPrincipal.memberId,
                            ).name
                        is RollingPaperPrincipal.External ->
                            externalMemberPersistencePort.findById(senderPrincipal.externalMemberId)?.name ?: ""
                    },
                replyToId = saved.replyToId?.value,
            ),
        )
    }

    /** 외부인 계정과 세션, 참여 기록을 한 트랜잭션에서 정리한다. 회원 주체면 404. */
    fun withdrawExternalMember(principal: RollingPaperPrincipal) {
        when (principal) {
            is RollingPaperPrincipal.Member ->
                throw BusinessException(RollingPaperExceptionCode.EXTERNAL_MEMBER_NOT_FOUND)
            is RollingPaperPrincipal.External -> {
                externalMemberPersistencePort.findByIdForUpdate(principal.externalMemberId)
                    ?: throw BusinessException(RollingPaperExceptionCode.EXTERNAL_MEMBER_NOT_FOUND)
                externalMemberRefreshTokenPersistencePort.deleteByExternalMemberId(principal.externalMemberId)
                externalMemberPersistencePort.hardDelete(principal.externalMemberId)
            }
        }
    }

    private fun resolveInviteOwner(inviteSlug: String): RollingPaperMember {
        if (!INVITE_SLUG_FORMAT.matches(inviteSlug)) throw BusinessException(RollingPaperExceptionCode.INVITE_NOT_FOUND)
        val owner =
            rollingPaperMemberPersistencePort.findByInviteSlug(inviteSlug)
                ?: throw BusinessException(RollingPaperExceptionCode.INVITE_NOT_FOUND)
        // 주인이 탈퇴·삭제면 404(비디퍼 PENDING·OB 는 받을 수 있다).
        if (!isReachable(owner)) throw BusinessException(RollingPaperExceptionCode.INVITE_NOT_FOUND)
        return owner
    }

    /**
     * 받는 참여자가 로그인해서 받을 수 있는 상태인지.
     * 회원이면 탈퇴(WITHDRAWN)·소프트삭제(deletedAt) 아님, 외부인이면 삭제 아님. 참조가 끊겼으면 false.
     */
    private fun isReachable(participant: RollingPaperMember): Boolean {
        participant.memberId?.let { memberId ->
            val member =
                try {
                    memberQueryUseCase.getMemberById(memberId)
                } catch (_: MemberNotFoundException) {
                    null
                }
            return ParticipantReachability.isReachable(member)
        }
        val externalMemberId = participant.externalMemberId ?: return false
        return ParticipantReachability.isReachable(externalMemberPersistencePort.findByIdForShare(externalMemberId))
    }

    private fun requireOpen() {
        if (!eventProperties.period.isOpenAt(clock.instant())) {
            throw BusinessException(RollingPaperExceptionCode.EVENT_NOT_OPEN)
        }
    }

    private fun validateContent(content: String) {
        if (content.isBlank()) throw BusinessException(RollingPaperExceptionCode.CONTENT_REQUIRED)
        // VARCHAR(200) 은 코드포인트 기준이라 UTF-16 길이가 아니라 코드 포인트로 센다(이모지 대응).
        if (content.codePointCount(0, content.length) > RollingPaper.MAX_CONTENT_LENGTH) {
            throw BusinessException(RollingPaperExceptionCode.CONTENT_TOO_LONG)
        }
    }

    private sealed interface ReceiverSpec {
        /** 이미 존재하는 받는 참여자(초대링크 주인·답장 원본 보낸이). */
        data class Existing(val participant: RollingPaperMember) : ReceiverSpec

        /** 회원 대상(03 목록). 저장 직전 getOrCreate 로 참여자를 확보한다. */
        data class ForMember(val memberId: MemberId) : ReceiverSpec
    }

    private companion object {
        private val INVITE_SLUG_FORMAT = Regex("^[a-z0-9]{${InviteSlugGenerator.LENGTH}}$")
    }
}
