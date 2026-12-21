package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.MyReceivedRollingPaperItem
import core.application.rollingPaper.presentation.response.MyReceivedRollingPaperV2Item
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersV2Response
import core.application.rollingPaper.presentation.response.MyRollingPaperResponse
import core.application.rollingPaper.presentation.response.MySentRollingPaperItem
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersV2Response
import core.application.rollingPaper.presentation.response.PendingRollingPaperItem
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperInvitePreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperPageItem
import core.application.rollingPaper.presentation.response.RollingPaperPageResponse
import core.application.rollingPaper.presentation.response.RollingPaperParticipantResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientInfo
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.service.ParticipantReachability
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.text.Collator
import java.time.Clock
import java.util.Locale

@Service
class RollingPaperQueryService(
    private val eventProperties: RollingPaperEventProperties,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val cohortTeams: CohortPersistencePort,
    private val recipientPersistencePort: RollingPaperRecipientPersistencePort,
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val rollingPaperGiftPersistencePort: RollingPaperGiftPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val participantAssembler: RollingPaperParticipantAssembler,
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
    private val externalMemberPersistencePort: ExternalMemberPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val clock: Clock,
) {
    /**
     * 이벤트 기간·상태. status 는 저장하지 않고 요청 시점 서버 시각으로 계산한다([start, end) 구간).
     * now 를 한 번만 구해 status 계산과 serverNow 응답에 같은 값을 쓴다(경계 순간에 둘이 어긋나지 않도록).
     */
    fun getEvent(): RollingPaperEventResponse {
        val now = clock.instant()
        val period = eventProperties.period
        return RollingPaperEventResponse(
            startAt = period.startAt,
            endAt = period.endAt,
            status = period.statusAt(now),
            serverNow = now,
        )
    }

    /**
     * 받는 사람 목록. 현재 기수 롤페 대상 회원(본인 제외)을 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순으로 준다(팀 미배정은 맨 뒤).
     * 검색·팀/파트 다중 필터는 FE.
     * alreadyWritten 은 '내가 쓴 수신자 id 집합'을 한 번 조회해 계산한다(수신자별 개별 조회 N+1 방지).
     * myTeamNumber 는 로그인 회원의 현재 기수 팀('내 팀만 보기'용), 없으면 null.
     */
    @Transactional(readOnly = true)
    fun getRecipients(memberId: MemberId): RollingPaperRecipientsResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val myTeamNumber = recipientPersistencePort.findTeamNumber(memberId, cohortId)
        // alreadyWritten 은 '내 참여자가 쓴 글의 받는 회원 id 집합'. 내 참여자 행이 없으면(아직 아무것도 안 씀) 빈 집합.
        // 조회라 참여자 행을 만들지 않으려고 find(생성 금지)를 쓴다.
        val writtenReceiverIds =
            currentMemberResolver.find(memberId)
                ?.let { rollingPaperPersistencePort.findWrittenReceiverMemberIds(it.id!!.value) }
                ?: emptySet()
        val recipients =
            recipientPersistencePort.findRecipients(cohortId)
                .asSequence()
                .filter { it.memberId != memberId.value }
                .sortedWith(RECIPIENT_ORDER)
                .map {
                    RollingPaperRecipientInfo(
                        memberId = it.memberId,
                        name = it.name,
                        teamNumber = it.teamNumber,
                        part = it.part,
                        alreadyWritten = it.memberId in writtenReceiverIds,
                    )
                }
                .toList()
        val teams =
            cohortTeams.findTeamsByCohortId(cohortId).map {
                RollingPaperRecipientsResponse.TeamOption(it.number, it.displayName)
            }
        return RollingPaperRecipientsResponse(myTeamNumber = myTeamNumber, recipients = recipients, teams = teams)
    }

    /**
     * 내 롤링페이퍼 요약(02·홈 뱃지·디퍼 홈 분기). isDeeper 는 참여자 행과 무관하게 isRecipient 로 계산한다.
     * 참여자 행이 없으면(아직 주고받은 적 없음) 숫자는 모두 0. find 만 써서 조회가 참여자를 만들지 않는다.
     */
    @Transactional(readOnly = true)
    fun getMyRollingPaper(memberId: MemberId): MyRollingPaperResponse =
        getMyRollingPaper(RollingPaperPrincipal.Member(memberId))

    /**
     * 외부인·회원 공용. 외부인은 `isDeeper = false` 고 name 은 external_members.name 이다.
     * 참여자 행이 아직 없으면(가입 직후) 숫자는 모두 0 이고 응답은 정상적으로 내려간다.
     */
    @Transactional(readOnly = true)
    fun getMyRollingPaper(principal: RollingPaperPrincipal): MyRollingPaperResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val (isDeeper, name) =
            when (principal) {
                is RollingPaperPrincipal.Member -> {
                    val deeper = recipientPersistencePort.isRecipient(principal.memberId, cohortId)
                    val memberName = memberQueryUseCase.getMemberById(principal.memberId).name
                    deeper to memberName
                }
                is RollingPaperPrincipal.External -> {
                    val external =
                        externalMemberPersistencePort.findById(principal.externalMemberId)
                            ?: throw BusinessException(RollingPaperExceptionCode.EXTERNAL_MEMBER_NOT_FOUND)
                    false to external.name
                }
            }
        val participantId = currentMemberResolver.find(principal)?.id?.value
        val receivedCount = participantId?.let { rollingPaperPersistencePort.countReceived(it, cohortId.value) } ?: 0
        val sentCount = participantId?.let { rollingPaperPersistencePort.countSent(it, cohortId.value) } ?: 0
        val newCount = participantId?.let { rollingPaperPersistencePort.countNewReceived(it, cohortId.value) } ?: 0
        return MyRollingPaperResponse(
            isDeeper = isDeeper,
            isExternal = principal is RollingPaperPrincipal.External,
            name = name,
            receivedCount = receivedCount,
            sentCount = sentCount,
            newCount = newCount,
        )
    }

    /**
     * 받은 롤페 목록(B3 받은 탭, 07-2 상세). 최신순·현재 기수·숨김 제외. 내가 받은 글이라 PRIVATE 도 전부 보인다.
     * 보낸 사람 표시는 상대 참여자 id 를 모아 조립기로 한 번에 만든다(N+1 금지).
     * canReply = 이벤트 진행 중(OPEN) && 보낸 사람 reachable. 작성(writeReply)이 OPEN 에만 되므로 기간도 함께 본다(기간 밖이면 버튼 숨김).
     */
    @Transactional(readOnly = true)
    fun getMyReceived(principal: RollingPaperPrincipal): MyReceivedRollingPapersResponse {
        val ctx = receivedContext(principal) ?: return MyReceivedRollingPapersResponse(emptyList())
        return MyReceivedRollingPapersResponse(ctx.items)
    }

    /**
     * 받은 롤페 목록 v2(#832). v1 결과를 그대로 쓰고 항목에 fromGift·hasReplied 만 더한다(v1 수정 시 v2 가 따로 놀지 않도록).
     * - fromGift: 받은 글 id 집합으로 gift.rolling_paper_id IN 조회해 한 번에 판정(N+1 금지).
     * - hasReplied: 내 참여자가 보낸 글 중 reply_to_id 가 '받은 글 id 집합'에 든 원본 id 를 한 번에 조회해 판정(숨김 제외는 기존 조회와 동일).
     */
    @Transactional(readOnly = true)
    fun getMyReceivedV2(principal: RollingPaperPrincipal): MyReceivedRollingPapersV2Response {
        val ctx = receivedContext(principal) ?: return MyReceivedRollingPapersV2Response(emptyList())
        val receivedIds = ctx.items.map { it.rollingPaperId }.toSet()
        val repliedOriginIds = rollingPaperPersistencePort.findRepliedOriginIds(ctx.participantId, receivedIds)
        val giftPaperIds = rollingPaperGiftPersistencePort.findClaimedRollingPaperIdsIn(receivedIds)
        val items =
            ctx.items.map {
                it.toV2(
                    fromGift = it.rollingPaperId in giftPaperIds,
                    hasReplied = it.rollingPaperId in repliedOriginIds,
                )
            }
        return MyReceivedRollingPapersV2Response(items)
    }

    /** 받은 목록 v1·v2 공용 컨텍스트. 참여자 행이 없으면 null(빈 목록). 항목 생성은 [toReceivedItem] 한 곳에만 둔다. */
    private fun receivedContext(principal: RollingPaperPrincipal): ReceivedContext? {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val open = eventProperties.period.isOpenAt(clock.instant())
        val participant = currentMemberResolver.find(principal) ?: return null
        val participantId = requireNotNull(participant.id).value
        val papers = rollingPaperPersistencePort.findReceived(participantId, cohortId.value)
        val senders = participantAssembler.assemble(papers.map { it.senderId }.toSet(), cohortId, cohort)
        val items = papers.map { toReceivedItem(it, senders.getValue(it.senderId), open) }
        return ReceivedContext(participantId, items)
    }

    private fun toReceivedItem(
        paper: RollingPaper,
        sender: RollingPaperParticipantResponse,
        open: Boolean,
    ): MyReceivedRollingPaperItem =
        MyReceivedRollingPaperItem(
            rollingPaperId = requireNotNull(paper.id).value,
            sender = sender,
            content = paper.content,
            stationery = paper.stationery,
            visibility = paper.visibility,
            isNew = paper.readAt == null,
            canReply = open && !sender.unknown,
            isReply = paper.isReply,
            createdAt = requireNotNull(paper.createdAt),
        )

    private fun MyReceivedRollingPaperItem.toV2(
        fromGift: Boolean,
        hasReplied: Boolean,
    ): MyReceivedRollingPaperV2Item =
        MyReceivedRollingPaperV2Item(
            rollingPaperId = rollingPaperId,
            sender = sender,
            content = content,
            stationery = stationery,
            visibility = visibility,
            isNew = isNew,
            canReply = canReply,
            isReply = isReply,
            fromGift = fromGift,
            hasReplied = hasReplied,
            createdAt = createdAt,
        )

    private data class ReceivedContext(
        val participantId: Long,
        val items: List<MyReceivedRollingPaperItem>,
    )

    /** 보낸 롤페 목록(B3 보낸 탭). 최신순·현재 기수·숨김 제외. 받는 사람 표시는 조립기로 한 번에. 읽음 여부는 노출하지 않는다. */
    @Transactional(readOnly = true)
    fun getMySent(principal: RollingPaperPrincipal): MySentRollingPapersResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val participant = currentMemberResolver.find(principal) ?: return MySentRollingPapersResponse(emptyList())
        val papers = rollingPaperPersistencePort.findSent(participant.id!!.value, cohortId.value)
        val receivers = participantAssembler.assemble(papers.map { it.receiverId }.toSet(), cohortId, cohort)
        val items =
            papers.map { paper ->
                MySentRollingPaperItem(
                    rollingPaperId = paper.id!!.value,
                    receiver = receivers.getValue(paper.receiverId),
                    content = paper.content,
                    stationery = paper.stationery,
                    visibility = paper.visibility,
                    createdAt = requireNotNull(paper.createdAt),
                )
            }
        return MySentRollingPapersResponse(items)
    }

    /**
     * 보낸 롤페 목록 v2(#832). v1 보낸 목록 + pendingRollingPapers(공유 완료했지만 아직 아무도 안 받은 SENT gift).
     * rollingPapers 는 v1 로직을 그대로 쓰고, pendingRollingPapers 는 내 참여자의 SENT gift(현재 기수, 작성 시각 내림차순)다.
     */
    @Transactional(readOnly = true)
    fun getMySentV2(principal: RollingPaperPrincipal): MySentRollingPapersV2Response {
        val rollingPapers = getMySent(principal).rollingPapers
        val participant =
            currentMemberResolver.find(principal)
                ?: return MySentRollingPapersV2Response(rollingPapers, emptyList())
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val pending =
            rollingPaperGiftPersistencePort
                .findSentByParticipant(requireNotNull(participant.id).value, cohortId.value)
                .map { it.toPendingItem() }
        return MySentRollingPapersV2Response(rollingPapers, pending)
    }

    private fun RollingPaperGift.toPendingItem(): PendingRollingPaperItem =
        PendingRollingPaperItem(
            giftId = requireNotNull(id).value,
            token = token,
            recipientName = recipientName,
            content = content,
            stationery = stationery,
            visibility = visibility,
            createdAt = requireNotNull(createdAt),
        )

    /**
     * 04 디퍼 페이지. 주인(memberId)이 현재 기수 디퍼가 아니면 404. 디퍼면 받은 롤페가 없어도(참여자 행 없음) 빈 목록.
     * owner 는 참여자 행과 무관하게 회원 id 로 조립한다(받은 적 없는 디퍼도 프로필 카드가 나와야 하므로).
     */
    @Transactional(readOnly = true)
    fun getMemberRollingPapers(
        targetMemberId: MemberId,
        viewerMemberId: MemberId,
    ): RollingPaperPageResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        if (!recipientPersistencePort.isRecipient(targetMemberId, cohortId)) {
            throw BusinessException(RollingPaperExceptionCode.PAGE_OWNER_NOT_FOUND)
        }
        val owner =
            participantAssembler.assembleByMemberIds(
                setOf(targetMemberId.value),
                cohortId,
                cohort,
            ).getValue(targetMemberId.value)
        val ownerParticipantId = currentMemberResolver.find(targetMemberId)?.id
        return buildPage(owner, ownerParticipantId, RollingPaperPrincipal.Member(viewerMemberId), cohortId, cohort)
    }

    /** D3 초대링크 페이지. 응답은 04 와 완전히 같다. slug 없음·주인 탈퇴·삭제면 404(이유 구분 안 함). */
    @Transactional(readOnly = true)
    fun getRollingPapersByInvite(
        inviteSlug: String,
        viewerPrincipal: RollingPaperPrincipal,
    ): RollingPaperPageResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val ownerParticipant = resolveInviteOwner(inviteSlug)
        val owner =
            participantAssembler.assemble(
                setOf(ownerParticipant.id!!),
                cohortId,
                cohort,
            ).getValue(ownerParticipant.id!!)
        return buildPage(owner, ownerParticipant.id, viewerPrincipal, cohortId, cohort)
    }

    /** D1 초대장 첫 화면. 비로그인 허용. 개인 식별 정보 없이 이름·받은 수·isMine 만. */
    @Transactional(readOnly = true)
    fun getInvitePreview(
        inviteSlug: String,
        viewerPrincipal: RollingPaperPrincipal?,
    ): RollingPaperInvitePreviewResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val ownerParticipant = resolveInviteOwner(inviteSlug)
        val owner =
            participantAssembler.assemble(
                setOf(ownerParticipant.id!!),
                cohortId,
                cohort,
            ).getValue(ownerParticipant.id!!)
        val receivedCount = rollingPaperPersistencePort.countReceived(ownerParticipant.id!!.value, cohortId.value)
        // isMine 은 표시용 memberId(디퍼만 값)가 아니라 참여자 id 로 비교한다 → 디퍼·비디퍼·외부인 모두 동일 규칙.
        val viewerParticipantId = viewerPrincipal?.let { currentMemberResolver.find(it)?.id }
        val isMine = viewerParticipantId != null && viewerParticipantId == ownerParticipant.id
        return RollingPaperInvitePreviewResponse(
            ownerName = requireNotNull(owner.name),
            receivedCount = receivedCount,
            isMine = isMine,
        )
    }

    /**
     * slug 로 주인 참여자를 찾고, 없거나 탈퇴·삭제면 404. 탈퇴·삭제 판단은 표시용 unknown 이 아니라
     * 작성 검증(#786)과 같은 [ParticipantReachability] 로 직접 한다(표시 규칙이 바뀌어도 404 규칙이 흔들리지 않게).
     */
    private fun resolveInviteOwner(inviteSlug: String): RollingPaperMember {
        val ownerParticipant =
            rollingPaperMemberPersistencePort.findByInviteSlug(inviteSlug)
                ?: throw BusinessException(RollingPaperExceptionCode.INVITE_NOT_FOUND)
        if (!isReachable(ownerParticipant)) throw BusinessException(RollingPaperExceptionCode.INVITE_NOT_FOUND)
        return ownerParticipant
    }

    /** 참여자가 로그인해서 받을 수 있는 상태인지. 회원이면 탈퇴·삭제 아님, 외부인이면 삭제 아님(작성 검증과 같은 규칙). */
    private fun isReachable(participant: RollingPaperMember): Boolean {
        participant.memberId?.let { memberId ->
            val member =
                try {
                    memberQueryUseCase.getMemberById(memberId)
                } catch (_: MemberNotFoundException) {
                    return false
                }
            return ParticipantReachability.isReachable(member)
        }
        val externalMemberId = participant.externalMemberId ?: return false
        return ParticipantReachability.isReachable(externalMemberPersistencePort.findById(externalMemberId))
    }

    /**
     * 04·D3 공용 페이지 조립. 주인 참여자 행이 없으면(04 의 받은 적 없는 디퍼) 빈 목록.
     * 마스킹은 도메인 [core.domain.rollingPaper.aggregate.RollingPaper.isContentVisibleTo] 로 판단하고,
     * 비밀 카드의 보낸 사람은 조립 대상에서 아예 빼 정보를 조회하지 않는다. writtenByMe 는 보낸 참여자 == 내 참여자 비교(비밀 카드도 계산).
     */
    private fun buildPage(
        owner: RollingPaperParticipantResponse,
        ownerParticipantId: RollingPaperMemberId?,
        viewerPrincipal: RollingPaperPrincipal,
        cohortId: CohortId,
        cohort: Int?,
    ): RollingPaperPageResponse {
        if (ownerParticipantId == null) return RollingPaperPageResponse(owner, 0, emptyList())
        val viewerParticipantId = currentMemberResolver.find(viewerPrincipal)?.id
        val receivedCount = rollingPaperPersistencePort.countReceived(ownerParticipantId.value, cohortId.value)
        val papers = rollingPaperPersistencePort.findReceived(ownerParticipantId.value, cohortId.value)
        val visibleSenderIds = papers.filter { it.isContentVisibleTo(viewerParticipantId) }.map { it.senderId }.toSet()
        val senders = participantAssembler.assemble(visibleSenderIds, cohortId, cohort)
        val items =
            papers.map { paper ->
                val visible = paper.isContentVisibleTo(viewerParticipantId)
                RollingPaperPageItem(
                    rollingPaperId = paper.id!!.value,
                    stationery = paper.stationery,
                    visibility = paper.visibility,
                    writtenByMe = viewerParticipantId != null && paper.senderId == viewerParticipantId,
                    isSecret = !visible,
                    sender = if (visible) senders.getValue(paper.senderId) else null,
                    content = if (visible) paper.content else null,
                    createdAt = if (visible) paper.createdAt else null,
                )
            }
        return RollingPaperPageResponse(owner, receivedCount, items)
    }

    private companion object {
        /**
         * 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순 → 동명이인은 memberId 로 안정 정렬.
         * 팀 미배정(teamNumber == null)은 맨 뒤로 보내고, 그 안에서도 이름 가나다순. 이름 정렬은 DB collation 과 무관하게 한국어 Collator 를 쓴다.
         */
        private val RECIPIENT_ORDER: Comparator<RollingPaperRecipient> =
            compareBy<RollingPaperRecipient, Int?>(nullsLast()) { it.teamNumber }
                .thenBy(Collator.getInstance(Locale.KOREAN), RollingPaperRecipient::name)
                .thenBy(RollingPaperRecipient::memberId)
    }
}
