package core.application.rollingPaper.application.service

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperTeamNudgePersistencePort
import core.persistence.expo.ExpoPriority
import core.persistence.expo.ExpoPushClient
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * 팀 격려 푸시 판정(#773)을 Fake/mock 포트 + 실제 발송기로 검증한다.
 * 기본 시나리오: 팀 7 = 회원 [1,2,3,4], 이번 글(id=100)은 1→2(같은 팀), 이미 쓴 팀원 [1,2](절반 2 도달) → 안 쓴 [3,4]에 발송.
 */
class TeamNudgeServiceTest {
    private val teamNudges = mock(RollingPaperTeamNudgePersistencePort::class.java)
    private val tokens = mock(NotificationPersistencePort::class.java)
    private val expo = mock(ExpoPushClient::class.java)
    private val service =
        TeamNudgeService(
            teamNudges,
            tokens,
            AbsenceReasonPushService(tokens, expo),
            Clock.fixed(Instant.parse("2026-12-20T00:00:00Z"), ZoneOffset.UTC),
        )

    private val cohort = CohortId(19)
    private val team = 7L
    private val members = listOf(MemberId(1), MemberId(2), MemberId(3), MemberId(4))

    private fun event(
        senderMemberId: Long? = 1L,
        receiverMemberId: Long? = 2L,
        rollingPaperId: Long = 100L,
    ) = RollingPaperWrittenEvent(
        rollingPaperId = rollingPaperId,
        cohortId = cohort,
        senderParticipantId = 11L,
        receiverParticipantId = 12L,
        senderMemberId = senderMemberId,
        receiverMemberId = receiverMemberId,
        senderName = "보낸사람",
        replyToId = null,
    )

    /** 기준 도달 happy path 스텁(각 테스트가 일부만 덮어씀). */
    private fun stubReached() {
        given(teamNudges.findCurrentCohortTeamId(MemberId(1), cohort)).willReturn(team)
        given(teamNudges.findCurrentCohortTeamId(MemberId(2), cohort)).willReturn(team)
        given(teamNudges.findTeamMemberIds(team, cohort)).willReturn(members)
        given(teamNudges.findMinWrittenIdWithinTeam(MemberId(1), members, cohort)).willReturn(100L)
        given(teamNudges.findTeamMembersWhoWroteWithinTeam(members, cohort)).willReturn(listOf(MemberId(1), MemberId(2)))
        given(teamNudges.recordNudgeIfAbsent(team, Instant.parse("2026-12-20T00:00:00Z"))).willReturn(true)
    }

    @Test
    fun `절반 이상 도달하면 아직 안 쓴 팀원에게 TEAM_NUDGE 를 보낸다`() {
        stubReached()
        given(tokens.findTokensForRecipients(listOf(MemberId(3), MemberId(4)))).willReturn(listOf("d3", "d4"))
        val type = NotificationMessageType.ROLLING_PAPER_TEAM_NUDGE

        service.handleWritten(event())

        verify(expo).sendBatch(
            listOf("d3", "d4"),
            type.title,
            type.format(emptyMap()),
            mapOf("type" to type.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )
    }

    @Test
    fun `쓴 팀원이 절반 미만이면 보내지 않는다`() {
        stubReached()
        given(teamNudges.findTeamMembersWhoWroteWithinTeam(members, cohort)).willReturn(listOf(MemberId(1)))

        service.handleWritten(event())

        verifyNoInteractions(expo)
    }

    @Test
    fun `받는 사람이 다른 팀이면 보내지 않는다`() {
        given(teamNudges.findCurrentCohortTeamId(MemberId(1), cohort)).willReturn(team)
        given(teamNudges.findCurrentCohortTeamId(MemberId(2), cohort)).willReturn(99L)

        service.handleWritten(event())

        verifyNoInteractions(expo)
    }

    @Test
    fun `이 글이 같은 팀원에게 쓴 첫 글이 아니면 계산하지 않는다`() {
        stubReached()
        given(teamNudges.findMinWrittenIdWithinTeam(MemberId(1), members, cohort)).willReturn(50L) // 100 != 50

        service.handleWritten(event())

        verifyNoInteractions(expo)
    }

    @Test
    fun `보낸 사람이 팀 미배정이면 보내지 않는다`() {
        given(teamNudges.findCurrentCohortTeamId(MemberId(1), cohort)).willReturn(null)

        service.handleWritten(event())

        verifyNoInteractions(expo)
    }

    @Test
    fun `외부인(회원 id 없음)이면 보내지 않는다`() {
        service.handleWritten(event(senderMemberId = null))
        service.handleWritten(event(receiverMemberId = null))

        verifyNoInteractions(teamNudges, tokens, expo)
    }

    @Test
    fun `이미 보낸 팀이면(UNIQUE) 보내지 않는다`() {
        stubReached()
        given(tokens.findTokensForRecipients(listOf(MemberId(3), MemberId(4)))).willReturn(listOf("d3", "d4"))
        given(teamNudges.recordNudgeIfAbsent(team, Instant.parse("2026-12-20T00:00:00Z"))).willReturn(false)

        service.handleWritten(event())

        verifyNoInteractions(expo)
    }

    @Test
    fun `대상 전원에게 유효 토큰이 없으면 기록도 발송도 하지 않는다`() {
        stubReached()
        given(tokens.findTokensForRecipients(listOf(MemberId(3), MemberId(4)))).willReturn(emptyList())

        service.handleWritten(event())

        verify(teamNudges, org.mockito.Mockito.never()).recordNudgeIfAbsent(team, Instant.parse("2026-12-20T00:00:00Z"))
        verifyNoInteractions(expo)
    }

    @Test
    fun `대상 중 한 명이라도 토큰이 있으면 기록 후 발송한다`() {
        stubReached()
        given(tokens.findTokensForRecipients(listOf(MemberId(3), MemberId(4)))).willReturn(listOf("d4"))
        val type = NotificationMessageType.ROLLING_PAPER_TEAM_NUDGE

        service.handleWritten(event())

        verify(teamNudges).recordNudgeIfAbsent(team, Instant.parse("2026-12-20T00:00:00Z"))
        verify(expo).sendBatch(
            listOf("d4"),
            type.title,
            type.format(emptyMap()),
            mapOf("type" to type.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )
    }

    @Test
    fun `모든 팀원이 이미 썼으면 보낼 대상이 없어 기록도 하지 않는다`() {
        stubReached()
        given(teamNudges.findTeamMembersWhoWroteWithinTeam(members, cohort)).willReturn(members)

        service.handleWritten(event())

        verify(teamNudges, org.mockito.Mockito.never()).recordNudgeIfAbsent(team, Instant.parse("2026-12-20T00:00:00Z"))
        verifyNoInteractions(expo)
    }
}
