package core.application.rollingPaper.application.service

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperTeamNudgePersistencePort
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 팀 격려 푸시(#773) 판정. 같은 팀원에게 롤페를 쓴 팀원이 팀원 수의 절반(올림) 이상이 되는 순간,
 * 아직 같은 팀원에게 안 쓴 팀원에게 1회 발송한다(팀당 이벤트 기간 1회).
 *
 * 계산은 이 글이 "보낸 사람이 같은 팀원에게 쓴 글 중 가장 작은 id"일 때만 수행한다
 * (누군가 처음 팀원에게 쓸 때만 작성자 수가 늘기 때문. 동시에 두 장 보낼 때 아무도 계산 안 하는 문제를 피한다).
 * 기록은 INSERT IGNORE 로 저장해 UNIQUE(team_id)로 1회만 보장하고, 발송은 트랜잭션 밖에서 한다.
 *
 * 기록([recordNudgeIfAbsent]) 전에 대상 전원의 **유효 토큰을 실제 발송과 같은 기준([NotificationPersistencePort.findTokensForRecipients],
 * 공유 기기 제외 포함)으로 센다**. 0개면 기록 없이 생략해 그 팀이 영구히 격려를 못 받는 일을 막는다.
 * 토큰이 1개라도 있으면 기록 후 발송하며, Expo 호출 실패는 기록을 되돌리지 않는다(중복 발송 방지).
 * 판정에서 빠지는 지점마다 생략 사유를 INFO 로그로 남긴다(id·숫자만, 이름·본문·토큰 원문은 남기지 않는다).
 */
@Service
class TeamNudgeService(
    private val teamNudges: RollingPaperTeamNudgePersistencePort,
    private val tokens: NotificationPersistencePort,
    private val pushes: AbsenceReasonPushService,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    fun handleWritten(event: RollingPaperWrittenEvent) {
        val senderMemberId = event.senderMemberId ?: return skip(event, "sender_external") // 외부인 작성 제외
        val receiverMemberId = event.receiverMemberId ?: return skip(event, "receiver_external") // 받는 사람 외부인 제외
        val cohortId = event.cohortId

        val senderTeamId =
            teamNudges.findCurrentCohortTeamId(MemberId(senderMemberId), cohortId)
                ?: return skip(event, "sender_no_team") // 팀 미배정
        val receiverTeamId =
            teamNudges.findCurrentCohortTeamId(MemberId(receiverMemberId), cohortId)
                ?: return skip(event, "receiver_no_team")
        if (senderTeamId != receiverTeamId) return skip(event, "different_team") // 같은 팀원에게 쓴 글만

        val teamMemberIds = teamNudges.findTeamMemberIds(senderTeamId, cohortId)
        if (teamMemberIds.isEmpty()) return skip(event, "empty_team")

        // 이 글이 "보낸 사람이 같은 팀원에게 쓴 첫 글"일 때만 계산(작성자 수가 느는 순간).
        val minWrittenId = teamNudges.findMinWrittenIdWithinTeam(MemberId(senderMemberId), teamMemberIds, cohortId)
        if (minWrittenId != event.rollingPaperId) return skip(event, "not_first_write")

        val authors = teamNudges.findTeamMembersWhoWroteWithinTeam(teamMemberIds, cohortId)
        val threshold = (teamMemberIds.size + 1) / 2 // 절반 올림
        if (authors.size < threshold) return skip(event, "below_threshold")

        val targets = teamMemberIds - authors.toSet() // 아직 같은 팀원에게 안 쓴 팀원
        if (targets.isEmpty()) return skip(event, "no_targets")

        // 발송과 같은 기준(공유 기기 제외)으로 유효 토큰을 센다. 0개면 기록 없이 생략한다.
        val deviceTokens = tokens.findTokensForRecipients(targets)
        if (deviceTokens.isEmpty()) return skip(event, "no_tokens")

        if (!teamNudges.recordNudgeIfAbsent(senderTeamId, clock.instant())) return skip(event, "already_sent")

        logger.info(
            "team nudge send teamId={} teamSize={} authorCount={} threshold={} " +
                "targetCount={} tokenCount={} rollingPaperId={}",
            senderTeamId,
            teamMemberIds.size,
            authors.size,
            threshold,
            targets.size,
            deviceTokens.size,
            event.rollingPaperId,
        )
        pushes.send(
            recipients = targets,
            type = NotificationMessageType.ROLLING_PAPER_TEAM_NUDGE,
            variables = emptyMap(),
            data = emptyMap(),
        )
    }

    private fun skip(
        event: RollingPaperWrittenEvent,
        reason: String,
    ) = logger.info("team nudge skip reason={} rollingPaperId={}", reason, event.rollingPaperId)
}
