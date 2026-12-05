package core.application.rollingPaper.application.service

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperEventStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperId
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
        isDeeper: Boolean = true,
        receivedCount: Int = 0,
        sentCount: Int = 0,
        newCount: Int = 0,
        memberName: String = "나",
        receivedPapers: List<RollingPaper> = emptyList(),
        assembleParticipants: List<RollingPaperMember> = emptyList(),
        assembleMembers: List<Member> = emptyList(),
        deeperTeams: Map<Long, Int?> = emptyMap(),
    ): RollingPaperQueryService {
        val memberPort = FakeMemberPort(myParticipantExists, assembleParticipants)
        val recipientPort = FakeRecipientPort(recipients, myTeamNumber, cohort, isDeeper, deeperTeams)
        val memberQuery = FakeMemberQuery(memberName, assembleMembers)
        val assembler = RollingPaperParticipantAssembler(memberPort, memberQuery, FakeExternalPort(), recipientPort)
        return RollingPaperQueryService(
            eventProperties = properties,
            cohortQueryUseCase = FakeCohortQueryUseCase(cohort),
            recipientPersistencePort = recipientPort,
            rollingPaperPersistencePort = FakeWrittenReceiverPort(writtenReceiverIds, receivedCount, sentCount, newCount, receivedPapers),
            currentMemberResolver = CurrentRollingPaperMemberResolver(memberPort),
            participantAssembler = assembler,
            memberQueryUseCase = memberQuery,
            clock = MutableClock(now),
        )
    }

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

    // --- 내 요약 ---

    @Test
    fun `내 요약은 isDeeper·이름·개수를 주고 참여자 행이 없으면 개수는 0 이다`() {
        val mine = service(isDeeper = true, receivedCount = 2, sentCount = 1, newCount = 1, memberName = "홍길동").getMyRollingPaper(MemberId(1))
        assertThat(mine.isDeeper).isTrue()
        assertThat(mine.name).isEqualTo("홍길동")
        assertThat(mine.receivedCount).isEqualTo(2)
        assertThat(mine.sentCount).isEqualTo(1)
        assertThat(mine.newCount).isEqualTo(1)

        val none = service(myParticipantExists = false, isDeeper = false, receivedCount = 99, newCount = 9).getMyRollingPaper(MemberId(1))
        assertThat(none.isDeeper).isFalse()
        assertThat(none.receivedCount).isZero()
        assertThat(none.sentCount).isZero()
        assertThat(none.newCount).isZero()
    }

    @Test
    fun `참여자 행이 없으면 받은·보낸 목록은 빈 목록이다`() {
        assertThat(service(myParticipantExists = false).getMyReceived(MemberId(1)).rollingPapers).isEmpty()
        assertThat(service(myParticipantExists = false).getMySent(MemberId(1)).rollingPapers).isEmpty()
    }

    @Test
    fun `받은 목록 canReply 는 OPEN 이고 보낸이가 reachable 일 때만 true 다`() {
        // 601=디퍼(회원10)가 보냄, 602=탈퇴 회원(11)이 보냄. 내 참여자 id=1(회원1).
        val papers = listOf(receivedPaper(601, senderParticipant = 501), receivedPaper(602, senderParticipant = 502))
        val participants = listOf(assembleParticipant(501, 10), assembleParticipant(502, 11))
        val membersForAssemble = listOf(assembleMember(10), assembleMember(11, MemberStatus.WITHDRAWN))
        val deeperTeams = mapOf(10L to 1)

        val openResponse =
            service(receivedPapers = papers, assembleParticipants = participants, assembleMembers = membersForAssemble, deeperTeams = deeperTeams)
                .getMyReceived(MemberId(1))
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 601L }.sender.isDeeper).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 601L }.canReply).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 602L }.sender.unknown).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 602L }.canReply).isFalse()

        // CLOSED 시점(now=end)에는 reachable 여도 전부 false
        val closedResponse =
            service(now = end, receivedPapers = papers, assembleParticipants = participants, assembleMembers = membersForAssemble, deeperTeams = deeperTeams)
                .getMyReceived(MemberId(1))
        assertThat(closedResponse.rollingPapers).allMatch { !it.canReply }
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

    private fun assembleMember(
        id: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
    ): Member = Member(id = MemberId(id), name = "회원$id", signupEmail = "m$id@x.io", part = MemberPart.SERVER, status = status)

    private fun assembleParticipant(
        participantId: Long,
        memberId: Long,
    ): RollingPaperMember = RollingPaperMember(id = RollingPaperMemberId(participantId), memberId = MemberId(memberId), inviteSlug = "a".repeat(16))

    /** 내가(참여자 1) 받은 글. 보낸 참여자 id 만 지정. */
    private fun receivedPaper(
        id: Long,
        senderParticipant: Long,
    ): RollingPaper =
        RollingPaper(
            id = RollingPaperId(id),
            senderId = RollingPaperMemberId(senderParticipant),
            receiverId = RollingPaperMemberId(1),
            cohortId = CohortId(cohort),
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "내용",
            requestKey = "r$id",
            createdAt = Instant.parse("2026-12-22T00:00:00Z"),
        )

    private class FakeRecipientPort(
        private val recipients: List<RollingPaperRecipient>,
        private val myTeamNumber: Int?,
        private val cohort: Long,
        private val deeper: Boolean,
        private val deeperTeams: Map<Long, Int?>,
    ) : RollingPaperRecipientPersistencePort {
        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> {
            require(cohortId.value == cohort) { "현재 기수 기준으로 조회해야 한다" }
            return recipients
        }

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean = deeper

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ): Int? = myTeamNumber

        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = deeperTeams.filterKeys { it in memberIds }
    }

    private class FakeWrittenReceiverPort(
        private val writtenReceiverIds: Set<Long>,
        private val receivedCount: Int,
        private val sentCount: Int,
        private val newCount: Int,
        private val receivedPapers: List<RollingPaper>,
    ) : RollingPaperPersistencePort {
        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = writtenReceiverIds

        override fun countReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = receivedCount

        override fun countSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): Int = sentCount

        override fun countNewReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = newCount

        override fun findReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = receivedPapers

        override fun findSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = receivedPapers

        override fun save(rollingPaper: RollingPaper): RollingPaper = throw NotImplementedError("조회 경로 미사용")

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = throw NotImplementedError("조회 경로 미사용")

        override fun findByIdOrNull(id: Long): RollingPaper? = throw NotImplementedError("조회 경로 미사용")
    }

    /** 내 참여자([exists])와 조립용 상대 참여자([participants])를 돌려주는 조회용 fake. */
    private class FakeMemberPort(
        private val exists: Boolean,
        private val participants: List<RollingPaperMember>,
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

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = participants.filter { it.id in ids }

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")
    }

    private class FakeExternalPort : ExternalMemberPersistencePort {
        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = emptyList()

        override fun save(externalMember: ExternalMember): ExternalMember = throw NotImplementedError("조회 경로 미사용")

        override fun findById(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ): ExternalMember? = throw NotImplementedError("조회 경로 미사용")
    }

    private class FakeMemberQuery(
        private val memberName: String,
        private val membersForAssemble: List<Member>,
    ) : MemberQueryUseCase {
        override fun getMemberById(memberId: MemberId): Member = Member(id = memberId, name = memberName, signupEmail = "m@x.io", status = MemberStatus.ACTIVE)

        override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = membersForAssemble.filter { it.id in memberIds }

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getAll() = throw NotImplementedError("미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("미사용")
    }

    private class FakeCohortQueryUseCase(
        private val active: Long,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = CohortId(active)

        override fun getActiveCohortValue(): String = active.toString()

        override fun findActiveCohortId(): CohortId = CohortId(active)
    }
}
