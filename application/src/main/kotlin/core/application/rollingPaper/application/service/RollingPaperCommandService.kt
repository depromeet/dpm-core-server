package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.inbound.command.RollingPaperWriteCommand
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 롤링페이퍼 작성.
 * 검증 순서: 이벤트 기간 → 받는 사람(현재 기수 소속·탈퇴 아님) → 본인 금지 → 내용 → 요청 키 중복.
 * 답장 여부는 두 사람 사이 가장 최근 글의 방향으로 판정해 저장하고, 작성 후 알림 이벤트를 발행한다.
 */
@Service
@Transactional
class RollingPaperCommandService(
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val memberCohortPersistencePort: MemberCohortPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val eventProperties: RollingPaperEventProperties,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    fun write(
        senderId: MemberId,
        receiverId: MemberId,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        content: String,
        requestKey: String,
    ): Long {
        if (!eventProperties.period.isOpenAt(clock.instant())) {
            throw BusinessException(RollingPaperExceptionCode.EVENT_NOT_OPEN)
        }

        // 발신자의 현재 기수 소속 검증은 @PreAuthorize(read:member) + CurrentCohortRoleResolver(활성 기수 소속·ACTIVE 요구)가 담당한다.
        // 예외인 cohort-less MASTER(신뢰된 관리자)는 의도적으로 허용한다. 수신자 검증은 아래에서 그대로 적용한다.
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        validateReceiver(receiverId, cohortId)

        if (senderId == receiverId) throw BusinessException(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED)

        validateContent(content)

        // 중복 전송 2단 방어 ①: 정상적인 재요청은 선조회로 걸러 DB 오류 로그를 남기지 않는다.
        if (rollingPaperPersistencePort.existsBySenderIdAndRequestKey(senderId.value, requestKey)) {
            throw BusinessException(RollingPaperExceptionCode.DUPLICATE_REQUEST)
        }

        val latestBetween = rollingPaperPersistencePort.findLatestBetween(senderId.value, receiverId.value)
        val rollingPaper =
            RollingPaper.write(
                RollingPaperWriteCommand(
                    senderId = senderId,
                    receiverId = receiverId,
                    cohortId = cohortId,
                    stationery = stationery,
                    visibility = visibility,
                    content = content,
                    requestKey = requestKey,
                ),
                latestBetween,
            )

        val saved =
            try {
                rollingPaperPersistencePort.save(rollingPaper)
            } catch (_: DataIntegrityViolationException) {
                // 중복 전송 2단 방어 ②: 선조회를 통과한 동시 요청은 (sender_id, request_key) UNIQUE 로 최종 차단.
                throw BusinessException(RollingPaperExceptionCode.DUPLICATE_REQUEST)
            }

        val sender = memberQueryUseCase.getMemberById(senderId)
        eventPublisher.publishEvent(
            RollingPaperWrittenEvent(
                rollingPaperId = requireNotNull(saved.id).value,
                cohortId = cohortId,
                senderId = senderId,
                receiverId = receiverId,
                senderName = sender.name,
                isReply = saved.isReply,
            ),
        )

        return requireNotNull(saved.id).value
    }

    /** 받는 사람은 현재 기수 소속이고 탈퇴·삭제되지 않아야 한다. 아니면 404. */
    private fun validateReceiver(
        receiverId: MemberId,
        cohortId: CohortId,
    ) {
        val receiver =
            try {
                memberQueryUseCase.getMemberById(receiverId)
            } catch (_: MemberNotFoundException) {
                throw BusinessException(RollingPaperExceptionCode.RECEIVER_NOT_FOUND)
            }
        if (receiver.deletedAt != null || receiver.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(RollingPaperExceptionCode.RECEIVER_NOT_FOUND)
        }
        if (!memberCohortPersistencePort.existsByMemberIdAndCohortId(receiverId.value, cohortId.value)) {
            throw BusinessException(RollingPaperExceptionCode.RECEIVER_NOT_FOUND)
        }
    }

    private fun validateContent(content: String) {
        if (content.isBlank()) throw BusinessException(RollingPaperExceptionCode.CONTENT_REQUIRED)
        // VARCHAR(200) 은 코드포인트 기준이라 UTF-16 길이가 아니라 코드 포인트로 센다(이모지 대응).
        if (content.codePointCount(0, content.length) > RollingPaper.MAX_CONTENT_LENGTH) {
            throw BusinessException(RollingPaperExceptionCode.CONTENT_TOO_LONG)
        }
    }
}
