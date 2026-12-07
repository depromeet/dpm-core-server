package core.application.rollingPaper.application.service

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperTeamNudgePersistencePort
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 팀 격려 푸시(#773) 판정. 같은 팀원에게 롤페를 쓴 팀원이 팀원 수의 절반(올림) 이상이 되는 순간,
 * 아직 같은 팀원에게 안 쓴 팀원에게 1회 발송한다(팀당 이벤트 기간 1회).
 *
 * 계산은 이 글이 "보낸 사람이 같은 팀원에게 쓴 글 중 가장 작은 id"일 때만 수행한다
 * (누군가 처음 팀원에게 쓸 때만 작성자 수가 늘기 때문. 동시에 두 장 보낼 때 아무도 계산 안 하는 문제를 피한다).
 * 기록은 INSERT IGNORE 로 저장해 UNIQUE(team_id)로 1회만 보장하고, 발송은 트랜잭션 밖에서 한다.
 */
@Service
class TeamNudgeService(
    private val teamNudges: RollingPaperTeamNudgePersistencePort,
    private val pushes: AbsenceReasonPushService,
    private val clock: Clock,
) {
    fun handleWritten(event: RollingPaperWrittenEvent) {
        val senderMemberId = event.senderMemberId ?: return // 외부인 작성 제외
        val receiverMemberId = event.receiverMemberId ?: return // 받는 사람 외부인 제외
        val cohortId = event.cohortId

        val senderTeamId = teamNudges.findCurrentCohortTeamId(MemberId(senderMemberId), cohortId) ?: return // 팀 미배정
        val receiverTeamId = teamNudges.findCurrentCohortTeamId(MemberId(receiverMemberId), cohortId) ?: return
        if (senderTeamId != receiverTeamId) return // 같은 팀원에게 쓴 글만

        val teamMemberIds = teamNudges.findTeamMemberIds(senderTeamId, cohortId)
        if (teamMemberIds.isEmpty()) return

        // 이 글이 "보낸 사람이 같은 팀원에게 쓴 첫 글"일 때만 계산(작성자 수가 느는 순간).
        val minWrittenId = teamNudges.findMinWrittenIdWithinTeam(MemberId(senderMemberId), teamMemberIds, cohortId)
        if (minWrittenId != event.rollingPaperId) return

        val authors = teamNudges.findTeamMembersWhoWroteWithinTeam(teamMemberIds, cohortId)
        val threshold = (teamMemberIds.size + 1) / 2 // 절반 올림
        if (authors.size < threshold) return

        val targets = teamMemberIds - authors.toSet() // 아직 같은 팀원에게 안 쓴 팀원
        if (targets.isEmpty()) return

        if (!teamNudges.recordNudgeIfAbsent(senderTeamId, clock.instant())) return // 이미 보낸 팀

        pushes.send(
            recipients = targets,
            type = NotificationMessageType.ROLLING_PAPER_TEAM_NUDGE,
            variables = emptyMap(),
            data = emptyMap(),
        )
    }
}
