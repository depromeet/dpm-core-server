package core.application.rollingPaper.application.service

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperEventStatus
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperMemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperQueryServiceTest {
    private val cohort = 19L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val properties =
        RollingPaperEventProperties(
            OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
            OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
        )

    private fun service(
        now: Instant = Instant.parse("2026-12-22T10:00:00Z"),
        recipients: List<RollingPaperRecipient> = emptyList(),
        writtenReceiverIds: Set<Long> = emptySet(),
        myTeamNumber: Int? = null,
        myParticipantExists: Boolean = true,
    ) = RollingPaperQueryService(
        eventProperties = properties,
        cohortQueryUseCase = FakeCohortQueryUseCase(cohort),
        recipientPersistencePort = FakeRecipientPort(recipients, myTeamNumber, cohort),
        rollingPaperPersistencePort = FakeWrittenReceiverPort(writtenReceiverIds),
        currentMemberResolver = CurrentRollingPaperMemberResolver(FakeMemberPort(myParticipantExists)),
        clock = MutableClock(now),
    )

    // --- 이벤트 ---

    @Test
    fun `이벤트 상태를 시작 직전·시작 정각·종료 직전·종료 정각 경계로 계산한다`() {
        assertThat(service(start.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.BEFORE)
        assertThat(service(start).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end).getEvent().status).isEqualTo(RollingPaperEventStatus.CLOSED)
    }

    @Test
    fun `startAt endAt 은 기간 값이고 serverNow 는 요청 시점 서버 시각과 같다`() {
        val now = Instant.parse("2026-12-22T10:00:00Z")

        val response = service(now).getEvent()

        assertThat(response.startAt).isEqualTo(start)
        assertThat(response.endAt).isEqualTo(end)
        assertThat(response.serverNow).isEqualTo(now)
    }

    // --- 받는 사람 목록 ---

    @Test
    fun `본인은 빼고 팀 번호 오름차순 - 같은 팀 내 이름 가나다순 - 미배정은 맨 뒤로 준다`() {
        val me = 1L
        val recipients =
            listOf(
                recipient(2, "하늘", teamNumber = 1),
                recipient(3, "가람", teamNumber = 2),
                recipient(4, "바다", teamNumber = 1),
                recipient(5, "나래", teamNumber = null),
                recipient(6, "자두", teamNumber = 2),
                recipient(me, "미르", teamNumber = 1),
            )

        val response = service(recipients = recipients).getRecipients(MemberId(me))

        assertThat(response.recipients.map { it.name }).containsExactly("바다", "하늘", "가람", "자두", "나래")
        assertThat(response.recipients.map { it.memberId }).containsExactly(4L, 2L, 3L, 6L, 5L)
    }

    @Test
    fun `alreadyWritten 은 내가 쓴 수신자면 true, 아니면 false 다`() {
        val recipients = listOf(recipient(2, "가람"), recipient(3, "나래"))

        val response = service(recipients = recipients, writtenReceiverIds = setOf(3L)).getRecipients(MemberId(1))

        assertThat(response.recipients.single { it.memberId == 2L }.alreadyWritten).isFalse()
        assertThat(response.recipients.single { it.memberId == 3L }.alreadyWritten).isTrue()
    }

    @Test
    fun `내 참여자 행이 없으면 아무도 alreadyWritten 이 아니다(조회가 참여자를 만들지 않는다)`() {
        val recipients = listOf(recipient(2, "가람"), recipient(3, "나래"))

        val response =
            service(recipients = recipients, writtenReceiverIds = setOf(3L), myParticipantExists = false)
                .getRecipients(MemberId(1))

        assertThat(response.recipients).allMatch { !it.alreadyWritten }
    }

    @Test
    fun `팀 번호와 파트가 없으면 null 로 내려준다`() {
        val recipients = listOf(recipient(2, "가람", teamNumber = null, part = null))

        val response = service(recipients = recipients).getRecipients(MemberId(1))

        val only = response.recipients.single()
        assertThat(only.teamNumber).isNull()
        assertThat(only.part).isNull()
    }

    @Test
    fun `myTeamNumber 는 로그인 회원의 현재 기수 팀이고 없으면 null 이다`() {
        assertThat(service(myTeamNumber = 3).getRecipients(MemberId(1)).myTeamNumber).isEqualTo(3)
        assertThat(service(myTeamNumber = null).getRecipients(MemberId(1)).myTeamNumber).isNull()
    }

    // ----------------------------------------------------------------------------
    // fixtures · fakes
    // ----------------------------------------------------------------------------

    private fun recipient(
        id: Long,
        name: String,
        teamNumber: Int? = 1,
        part: MemberPart? = MemberPart.SERVER,
    ): RollingPaperRecipient = RollingPaperRecipient(memberId = id, name = name, teamNumber = teamNumber, part = part)

    private class FakeRecipientPort(
        private val recipients: List<RollingPaperRecipient>,
        private val myTeamNumber: Int?,
        private val cohort: Long,
    ) : RollingPaperRecipientPersistencePort {
        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> {
            require(cohortId.value == cohort) { "현재 기수 기준으로 조회해야 한다" }
            return recipients
        }

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean = throw NotImplementedError("조회 경로 미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ): Int? = myTeamNumber
    }

    private class FakeWrittenReceiverPort(
        private val writtenReceiverIds: Set<Long>,
    ) : RollingPaperPersistencePort {
        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = writtenReceiverIds

        override fun save(rollingPaper: RollingPaper): RollingPaper = throw NotImplementedError("조회 경로 미사용")

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = throw NotImplementedError("조회 경로 미사용")

        override fun findByIdOrNull(id: Long): RollingPaper? = throw NotImplementedError("조회 경로 미사용")
    }

    /** 내 참여자만 돌려주는 조회용 fake. [exists] 가 false 면 참여자 행이 없다. */
    private class FakeMemberPort(
        private val exists: Boolean,
    ) : RollingPaperMemberPersistencePort {
        override fun findByMemberId(memberId: MemberId): RollingPaperMember? =
            if (exists) {
                RollingPaperMember(
                    id = RollingPaperMemberId(memberId.value),
                    memberId = memberId,
                    inviteSlug = "a1b2c3d4e5f6g7h8",
                )
            } else {
                null
            }

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember = throw NotImplementedError("조회 경로 미사용")

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")
    }

    private class FakeCohortQueryUseCase(
        private val active: Long,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = CohortId(active)

        override fun getActiveCohortValue(): String = active.toString()

        override fun findActiveCohortId(): CohortId = CohortId(active)
    }
}
