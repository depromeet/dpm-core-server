package core.application.community.meetup.application.service

import core.application.common.exception.BusinessException
import core.application.community.meetup.application.exception.MeetupExceptionCode
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class MeetupQueryServiceTest {
    private val host = MemberId(100)
    private val viewer = MemberId(200)
    private val meetAtA = LocalDateTime.of(2027, 1, 15, 19, 0)
    private val meetAtB = LocalDateTime.of(2027, 1, 20, 19, 0)

    private fun fixture(): Fixture {
        val meetups = FakeMeetupPersistencePort()
        val participants = FakeMeetupParticipantPersistencePort()
        val service =
            MeetupQueryService(
                meetupPersistencePort = meetups,
                participantPersistencePort = participants,
                imageUrlResolver = core.application.community.meetup.application.service.MeetupImageUrlResolver(),
                shareUrlResolver =
                    core.application.community.meetup.application.service.MeetupShareUrlResolver("https://example.com/community/meetups"),
            )
        return Fixture(meetups, participants, service)
    }

    @Test
    fun `목록은 OPEN·FULL 만 노출하고 CLOSED·CANCELED 는 제외한다`() {
        val f = fixture()
        val open = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtA)
        val closed = saveMeetup(f, host, status = MeetupStatus.CLOSED, meetAt = meetAtB)
        seedParticipant(f, open, host)
        seedParticipant(f, closed, host)

        val resp = f.service.listActive(category = null, viewerMemberId = viewer)
        assertThat(resp.meetups.map { it.meetupId }).containsExactly(open.value)
    }

    @Test
    fun `카테고리 필터는 enum 만 허용한다`() {
        val f = fixture()
        assertThatThrownBy { f.service.listActive(category = "UNKNOWN", viewerMemberId = viewer) }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == MeetupExceptionCode.CATEGORY_INVALID.code }
    }

    @Test
    fun `상세 응답은 참여자 memberId 만 돌려주고 openChat 은 참여자에게만 보인다`() {
        val f = fixture()
        val mid = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtA, openChat = "https://open.kakao.com/o/ABC")
        seedParticipant(f, mid, host)
        seedParticipant(f, mid, viewer)

        val detail = f.service.getDetail(mid, viewer)
        assertThat(detail.viewerRole).isEqualTo("PARTICIPANT")
        assertThat(detail.isJoined).isTrue()
        assertThat(detail.openChat.isVisible).isTrue()
        assertThat(detail.openChat.link).isEqualTo("https://open.kakao.com/o/ABC")
    }

    @Test
    fun `비참여자는 openChat 링크를 받지 못한다`() {
        val f = fixture()
        val mid = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtA, openChat = "https://open.kakao.com/o/ABC")
        seedParticipant(f, mid, host)

        val detail = f.service.getDetail(mid, viewer)
        assertThat(detail.viewerRole).isEqualTo("GUEST")
        assertThat(detail.openChat.isVisible).isFalse()
        assertThat(detail.openChat.link).isNull()
    }

    @Test
    fun `CANCELED 상태에서는 openChat 링크를 모두에게 숨긴다`() {
        val f = fixture()
        val mid = saveMeetup(f, host, status = MeetupStatus.CANCELED, meetAt = meetAtA, openChat = "https://open.kakao.com/o/ABC")
        seedParticipant(f, mid, host)

        val detail = f.service.getDetail(mid, host)
        assertThat(detail.openChat.isVisible).isFalse()
        assertThat(detail.openChat.link).isNull()
    }

    @Test
    fun `내 모임 UPCOMING + ALL 은 개설·참여 모두 반환한다`() {
        val f = fixture()
        val hosted = saveMeetup(f, viewer, status = MeetupStatus.OPEN, meetAt = meetAtA)
        seedParticipant(f, hosted, viewer)

        val joined = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtB)
        seedParticipant(f, joined, host)
        seedParticipant(f, joined, viewer)

        val resp = f.service.listMy(viewer, MyMeetupPeriod.UPCOMING, MyMeetupRole.ALL)
        assertThat(resp.meetups.map { it.meetupId }).containsExactlyInAnyOrder(hosted.value, joined.value)
    }

    @Test
    fun `내 모임 HOSTED 는 개설한 것만 반환한다`() {
        val f = fixture()
        val hosted = saveMeetup(f, viewer, status = MeetupStatus.OPEN, meetAt = meetAtA)
        seedParticipant(f, hosted, viewer)
        val joined = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtB)
        seedParticipant(f, joined, host)
        seedParticipant(f, joined, viewer)

        val resp = f.service.listMy(viewer, MyMeetupPeriod.UPCOMING, MyMeetupRole.HOSTED)
        assertThat(resp.meetups.map { it.meetupId }).containsExactly(hosted.value)
        assertThat(resp.meetups.first().myRole).isEqualTo("HOST")
    }

    @Test
    fun `공유 응답은 shareUrl 을 meetupId 로 구성한다`() {
        val f = fixture()
        val mid = saveMeetup(f, host, status = MeetupStatus.OPEN, meetAt = meetAtA)
        seedParticipant(f, mid, host)

        val resp = f.service.getShare(mid)
        assertThat(resp.shareUrl).endsWith("/${mid.value}")
        assertThat(resp.title).isEqualTo("테스트 모임")
    }

    private fun saveMeetup(
        f: Fixture,
        host: MemberId,
        status: MeetupStatus,
        meetAt: LocalDateTime,
        openChat: String? = null,
    ): MeetupId {
        val base =
            Meetup.create(
                hostMemberId = host,
                category = MeetupCategory.CAREER,
                title = "테스트 모임",
                description = "테스트 소개",
                meetAt = meetAt,
                place = MeetupPlace("곳", "주소", ""),
                placeDetail = null,
                capacity = 4,
                representativeImageId = null,
                now = LocalDateTime.now(),
            )
        if (status != MeetupStatus.OPEN) {
            when (status) {
                MeetupStatus.CANCELED -> base.cancel(LocalDateTime.now())
                MeetupStatus.FULL -> base.recomputeCapacityStatus(999)
                MeetupStatus.CLOSED -> {
                    // closeIfPast 는 공개 메서드지만 테스트에선 수동 상태 조작이 필요하다 → fake 저장소에 CLOSED 직접 저장
                }
                else -> Unit
            }
        }
        if (openChat != null) {
            base.setOpenChat(core.domain.community.meetup.vo.OpenChatLink(openChat), LocalDateTime.now())
        }
        val saved = f.meetups.save(base)
        val id = saved.id ?: error("no id after save")
        if (status == MeetupStatus.CLOSED) {
            // 직접 CLOSED 로 저장 (recreate)
            val closed =
                Meetup(
                    id = id,
                    hostMemberId = saved.hostMemberId,
                    category = saved.category,
                    title = saved.title,
                    description = saved.description,
                    meetAt = saved.meetAt,
                    place = saved.place,
                    placeDetail = saved.placeDetail,
                    capacity = saved.capacity,
                    representativeImageId = saved.representativeImageId,
                    openChatLink = saved.openChatLink,
                    openChatRegisteredAt = saved.openChatRegisteredAt,
                    status = MeetupStatus.CLOSED,
                    firstJoinNotifiedAt = saved.firstJoinNotifiedAt,
                    createdAt = saved.createdAt,
                    updatedAt = saved.updatedAt,
                    canceledAt = saved.canceledAt,
                )
            f.meetups.save(closed)
        }
        return id
    }

    private fun seedParticipant(
        f: Fixture,
        meetupId: MeetupId,
        memberId: MemberId,
    ) {
        f.participants.save(MeetupParticipant.create(meetupId, memberId, LocalDateTime.now()))
    }

    private data class Fixture(
        val meetups: FakeMeetupPersistencePort,
        val participants: FakeMeetupParticipantPersistencePort,
        val service: MeetupQueryService,
    )
}
