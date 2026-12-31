package core.application.community.meetup.application.service

import core.application.common.exception.BusinessException
import core.application.community.meetup.application.exception.MeetupExceptionCode
import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.application.support.MutableClock
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.notification.GatheringNotificationType
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.query.MemberNameRoleQueryModel
import core.domain.member.vo.MemberId
import core.domain.team.vo.TeamId
import core.domain.team.vo.TeamNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime

class MeetupParticipantCommandServiceTest {
    private val now = Instant.parse("2027-01-10T09:00:00Z")
    private val meetAt = LocalDateTime.of(2027, 2, 1, 19, 0)
    private val hostId = MemberId(100)
    private val memberA = MemberId(200)
    private val memberB = MemberId(300)
    private val memberC = MemberId(400)

    private fun fixture(): Fixture {
        val meetups = FakeMeetupPersistencePort()
        val participants = FakeMeetupParticipantPersistencePort()
        val clock = MutableClock(now)
        val pushCommand = FakeInboxNotificationPushCommandUseCase()
        val dispatcher = MeetupNotificationDispatcher(pushCommand, clock)
        val memberQuery = FakeMemberQueryUseCase()
        memberQuery.seed(memberA, name = "디퍼A")
        memberQuery.seed(memberB, name = "디퍼B")
        memberQuery.seed(memberC, name = "디퍼C")
        memberQuery.seed(hostId, name = "개설자")
        val service = MeetupParticipantCommandService(meetups, participants, memberQuery, dispatcher, clock)
        val meetup =
            meetups.save(
                Meetup.create(
                    hostMemberId = hostId,
                    category = MeetupCategory.CAREER,
                    title = "테스트 모임",
                    description = "테스트 소개",
                    meetAt = meetAt,
                    place = MeetupPlace("곳", "주소", ""),
                    placeDetail = null,
                    capacity = 3,
                    representativeImageId = null,
                    now = LocalDateTime.now(),
                ),
            )
        val mid = meetup.id ?: error("no id")
        // 개설자 1인 선참여
        participants.save(
            core.domain.community.meetup.aggregate.MeetupParticipant.create(mid, hostId, LocalDateTime.now()),
        )
        return Fixture(meetups, participants, service, mid, pushCommand)
    }

    @Test
    fun `참여하면 활성 참여자 수가 증가하고 상태가 적절히 전이된다`() {
        val f = fixture()

        val resp = f.service.join(f.meetupId, memberA)

        assertThat(resp.participantCount).isEqualTo(2)
        assertThat(resp.capacity).isEqualTo(3)
        assertThat(resp.openChatRegistered).isFalse()
    }

    @Test
    fun `정원이 차면 FULL 로 전이한다`() {
        val f = fixture()

        f.service.join(f.meetupId, memberA)
        f.service.join(f.meetupId, memberB) // 3/3
        val meetup = f.meetups.findById(f.meetupId)
        assertThat(meetup?.status?.name).isEqualTo("FULL")
    }

    @Test
    fun `정원 마감 상태에서 참여하면 409-02 다`() {
        val f = fixture()
        f.service.join(f.meetupId, memberA)
        f.service.join(f.meetupId, memberB) // FULL

        assertThatThrownBy { f.service.join(f.meetupId, memberC) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.CAPACITY_FULL.code }
    }

    @Test
    fun `이미 참여 중이면 409-01 다`() {
        val f = fixture()
        f.service.join(f.meetupId, memberA)

        assertThatThrownBy { f.service.join(f.meetupId, memberA) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.ALREADY_JOINED.code }
    }

    @Test
    fun `종료·취소된 모임 참여는 409-03 다`() {
        val f = fixture()
        val meetup = f.meetups.findById(f.meetupId) ?: error("no meetup")
        meetup.cancel(LocalDateTime.now())
        f.meetups.save(meetup)

        assertThatThrownBy { f.service.join(f.meetupId, memberA) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.NOT_JOINABLE_STATUS.code }
    }

    @Test
    fun `내 참여 취소는 canceled_at 을 세팅하고 재참여 가능하다`() {
        val f = fixture()
        f.service.join(f.meetupId, memberA)

        f.service.leave(f.meetupId, memberA)
        assertThat(f.participants.countActive(f.meetupId)).isEqualTo(1)

        // 재참여
        val resp = f.service.join(f.meetupId, memberA)
        assertThat(resp.participantCount).isEqualTo(2)
    }

    @Test
    fun `개설자는 자기 참여 취소 API 를 쓸 수 없다 (409-04)`() {
        val f = fixture()

        assertThatThrownBy { f.service.leave(f.meetupId, hostId) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.HOST_CANNOT_SELF_CANCEL.code }
    }

    @Test
    fun `참여 이력이 없는 멤버가 취소하면 404-03 이다`() {
        val f = fixture()

        assertThatThrownBy { f.service.leave(f.meetupId, memberA) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.PARTICIPANT_NOT_FOUND.code }
    }

    @Test
    fun `첫 참여자가 들어오면 FIRST_JOIN 알림이 발행된다 (오픈채팅 미등록 분기)`() {
        val f = fixture()

        f.service.join(f.meetupId, memberA)

        val recorded =
            f.pushCommand.allOf(GatheringNotificationType.GATHERING_FIRST_JOIN_NO_CHAT.code).singleOrNull()
        assertThat(recorded).isNotNull
        assertThat(recorded?.recipientIds).containsExactly(hostId)
    }

    @Test
    fun `두 번째 참여자가 들어오면 FIRST_JOIN 알림이 중복 발행되지 않는다`() {
        val f = fixture()
        f.service.join(f.meetupId, memberA)
        f.pushCommand.clear()

        f.service.join(f.meetupId, memberB)

        assertThat(f.pushCommand.allOf(GatheringNotificationType.GATHERING_FIRST_JOIN_NO_CHAT.code)).isEmpty()
        assertThat(f.pushCommand.allOf(GatheringNotificationType.GATHERING_FIRST_JOIN_WITH_CHAT.code)).isEmpty()
    }

    @Test
    fun `참여자가 취소하면 PARTICIPANT_CANCELED 알림이 발행된다`() {
        val f = fixture()
        f.service.join(f.meetupId, memberA)
        f.pushCommand.clear()

        f.service.leave(f.meetupId, memberA)

        val recorded =
            f.pushCommand.allOf(GatheringNotificationType.GATHERING_PARTICIPANT_CANCELED.code).singleOrNull()
        assertThat(recorded).isNotNull
        assertThat(recorded?.recipientIds).containsExactly(hostId)
        assertThat(recorded?.notification?.body).contains("디퍼A").contains("1/3")
    }

    private data class Fixture(
        val meetups: FakeMeetupPersistencePort,
        val participants: FakeMeetupParticipantPersistencePort,
        val service: MeetupParticipantCommandService,
        val meetupId: MeetupId,
        val pushCommand: FakeInboxNotificationPushCommandUseCase,
    )
}

/** 테스트용 멤버 조회. name 만 필요하므로 최소 구성만 저장한다. */
private class FakeMemberQueryUseCase : MemberQueryUseCase {
    private val members = mutableMapOf<Long, Member>()

    fun seed(
        memberId: MemberId,
        name: String,
    ) {
        members[memberId.value] =
            Member(
                id = memberId,
                name = name,
                signupEmail = "$name@example.com",
                status = MemberStatus.ACTIVE,
            )
    }

    override fun getMemberById(memberId: MemberId): Member = members[memberId.value] ?: error("member not seeded: $memberId")

    override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = memberIds.mapNotNull { members[it.value] }

    override fun getAll(): List<Member> = members.values.toList()

    override fun getMemberNameRoleByMemberId(memberId: MemberId): List<MemberNameRoleQueryModel> = emptyList()

    override fun getMemberTeamNumber(memberId: MemberId): TeamNumber = error("not supported in test")

    override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>): Map<MemberId, TeamNumber> = emptyMap()

    override fun getMemberTeamId(memberId: MemberId): TeamId = error("not supported in test")

    override fun findAllMemberIdsByCohortIdAndAuthorityId(
        cohortId: CohortId,
        authorityId: AuthorityId,
    ): List<MemberId> = emptyList()

    override fun getMemberIdsByCohortId(cohortId: CohortId): List<MemberId> = emptyList()
}
