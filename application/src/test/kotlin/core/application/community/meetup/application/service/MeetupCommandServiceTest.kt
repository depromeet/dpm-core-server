package core.application.community.meetup.application.service

import core.application.common.exception.BusinessException
import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.application.community.meetup.presentation.request.MeetupCreateRequest
import core.application.community.meetup.presentation.request.MeetupOpenChatUpdateRequest
import core.application.community.meetup.presentation.request.MeetupPlaceRequest
import core.application.community.meetup.presentation.request.MeetupUpdateRequest
import core.application.support.MutableClock
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.notification.GatheringNotificationType
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class MeetupCommandServiceTest {
    private val now = Instant.parse("2027-01-10T09:00:00Z")
    private val meetAt = LocalDateTime.of(2027, 2, 1, 19, 0)
    private val hostId = MemberId(100)
    private val otherId = MemberId(200)

    private fun fixture(): Fixture {
        val meetups = FakeMeetupPersistencePort()
        val participants = FakeMeetupParticipantPersistencePort()
        val images = FakeImagePersistencePort()
        val clock = MutableClock(now)
        val pushCommand = FakeInboxNotificationPushCommandUseCase()
        val dispatcher = MeetupNotificationDispatcher(pushCommand, clock)
        val service = MeetupCommandService(meetups, participants, images, dispatcher, clock)
        return Fixture(meetups, participants, images, clock, service, pushCommand)
    }

    @Test
    fun `모임 개설 시 저장되고 개설자 참여자 1건이 함께 생성된다`() {
        val f = fixture()

        val response = f.service.create(hostId, validCreateRequest())

        assertThat(response.meetupId).isPositive()
        assertThat(response.status).isEqualTo(MeetupStatus.OPEN.name)
        assertThat(f.meetups.store).hasSize(1)
        assertThat(f.participants.store.values.map { it.memberId }).containsExactly(hostId)
    }

    @Test
    fun `과거 일시로 개설하면 400-02 다`() {
        val f = fixture()
        val past = LocalDateTime.ofInstant(now.minusSeconds(60), ZoneOffset.UTC)

        assertCode(MeetupExceptionCode.MEET_AT_INVALID) {
            f.service.create(hostId, validCreateRequest().copy(meetAt = past))
        }
    }

    @Test
    fun `장소 name 공백이면 400-03 다`() {
        val f = fixture()

        assertCode(MeetupExceptionCode.PLACE_INVALID) {
            f.service.create(hostId, validCreateRequest().copy(place = MeetupPlaceRequest(name = "")))
        }
    }

    @Test
    fun `카테고리 enum 이 아니면 400-07 다`() {
        val f = fixture()

        assertCode(MeetupExceptionCode.CATEGORY_INVALID) {
            f.service.create(hostId, validCreateRequest().copy(category = "UNKNOWN"))
        }
    }

    @Test
    fun `대표 이미지가 본인 소유가 아니면 400-06 다`() {
        val f = fixture()
        f.images.seed(imageId = 9, ownerMemberId = otherId)

        assertCode(MeetupExceptionCode.REPRESENTATIVE_IMAGE_INVALID) {
            f.service.create(hostId, validCreateRequest().copy(representativeImageId = 9))
        }
    }

    @Test
    fun `본인 소유 이미지면 개설 성공한다`() {
        val f = fixture()
        f.images.seed(imageId = 9, ownerMemberId = hostId)

        val resp = f.service.create(hostId, validCreateRequest().copy(representativeImageId = 9))
        assertThat(resp.meetupId).isPositive()
    }

    @Test
    fun `개설자가 아닌 멤버가 수정하면 403 이다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())

        assertCode(MeetupExceptionCode.HOST_ONLY) {
            f.service.update(
                meetupId = MeetupId(created.meetupId),
                hostMemberId = otherId,
                request = MeetupUpdateRequest(title = "new title"),
            )
        }
    }

    @Test
    fun `모임 수정 시 일정 변경하면 ScheduleChanged 이벤트가 발행된다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        // 참여자 1명 추가 (개설자 외)
        f.participants.save(MeetupParticipant.create(mid, otherId, LocalDateTime.now()))

        val newMeetAt = meetAt.plusHours(2)
        val updated = f.service.update(mid, hostId, MeetupUpdateRequest(meetAt = newMeetAt))

        assertThat(updated.meetAt).isEqualTo(newMeetAt)
        val recorded =
            f.pushCommand.allOf(GatheringNotificationType.GATHERING_SCHEDULE_CHANGED.code).singleOrNull()
        assertThat(recorded).isNotNull
        assertThat(recorded?.recipientIds).containsExactly(otherId)
    }

    @Test
    fun `모임 전체 취소 시 Canceled 이벤트가 발행되고 수신자에 개설자는 제외된다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        f.participants.save(MeetupParticipant.create(mid, otherId, LocalDateTime.now()))

        f.service.cancel(mid, hostId)

        val recorded = f.pushCommand.allOf(GatheringNotificationType.GATHERING_CANCELED.code).singleOrNull()
        assertThat(recorded).isNotNull
        assertThat(recorded?.recipientIds).containsExactly(otherId)
        assertThat(recorded?.notification?.title).isNotBlank
    }

    @Test
    fun `오픈채팅 최초 등록 시 OpenChatRegistered 이벤트가 발행된다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        f.participants.save(MeetupParticipant.create(mid, otherId, LocalDateTime.now()))

        f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("https://open.kakao.com/o/first"))

        val recorded =
            f.pushCommand.allOf(GatheringNotificationType.GATHERING_OPEN_CHAT_REGISTERED.code).singleOrNull()
        assertThat(recorded).isNotNull
        assertThat(recorded?.recipientIds).containsExactly(otherId)
    }

    @Test
    fun `오픈채팅 재등록 시 OpenChatRegistered 알림이 다시 발행되지 않는다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        f.participants.save(MeetupParticipant.create(mid, otherId, LocalDateTime.now()))
        f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("https://open.kakao.com/o/a"))
        f.pushCommand.clear()

        f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("https://open.kakao.com/o/b"))

        assertThat(f.pushCommand.allOf(GatheringNotificationType.GATHERING_OPEN_CHAT_REGISTERED.code)).isEmpty()
    }

    @Test
    fun `모임 수정 시 capacity 를 현재 참여 인원 미만으로 줄이면 400-04 다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest().copy(capacity = 4))
        val mid = MeetupId(created.meetupId)
        // 개설자 포함 3명
        f.participants.save(MeetupParticipant.create(mid, otherId, LocalDateTime.now()))
        f.participants.save(MeetupParticipant.create(mid, MemberId(300), LocalDateTime.now()))

        assertCode(MeetupExceptionCode.CAPACITY_SHRINK_INVALID) {
            // 현재 3명이지만 2명으로 축소 시도 → CAPACITY_MIN 통과(2), 참여자 축소 검증에서 실패
            f.service.update(mid, hostId, MeetupUpdateRequest(capacity = 2))
        }
    }

    @Test
    fun `종료·취소된 모임은 수정할 수 없다 (409-05)`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        val meetup = f.meetups.findById(mid) ?: error("not found")
        meetup.cancel(at = LocalDateTime.now())
        f.meetups.save(meetup)

        assertCode(MeetupExceptionCode.MEETUP_NOT_EDITABLE) {
            f.service.update(mid, hostId, MeetupUpdateRequest(title = "x"))
        }
    }

    @Test
    fun `모임 전체 취소는 개설자만 가능하며 상태가 CANCELED 로 바뀐다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)

        assertCode(MeetupExceptionCode.HOST_ONLY) { f.service.cancel(mid, otherId) }

        f.service.cancel(mid, hostId)
        val meetup = f.meetups.findById(mid)
        assertThat(meetup?.status).isEqualTo(MeetupStatus.CANCELED)
        assertThat(meetup?.canceledAt).isNotNull()
    }

    @Test
    fun `이미 취소된 모임을 다시 취소하면 409-06 이다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        f.service.cancel(mid, hostId)

        assertCode(MeetupExceptionCode.MEETUP_ALREADY_TERMINATED) { f.service.cancel(mid, hostId) }
    }

    @Test
    fun `오픈채팅 최초 등록 시 openChatRegisteredAt 이 세팅된다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)

        val response =
            f.service.updateOpenChat(
                meetupId = mid,
                hostMemberId = hostId,
                request = MeetupOpenChatUpdateRequest("https://open.kakao.com/o/abc"),
            )

        assertThat(response.isRegistered).isTrue()
        assertThat(response.link).isEqualTo("https://open.kakao.com/o/abc")
        assertThat(f.meetups.findById(mid)?.openChatRegisteredAt).isNotNull()
    }

    @Test
    fun `오픈채팅 재등록은 registeredAt 을 갱신하지 않는다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)
        f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("https://open.kakao.com/o/a"))
        val firstRegisteredAt = f.meetups.findById(mid)?.openChatRegisteredAt

        f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("https://open.kakao.com/o/b"))

        assertThat(f.meetups.findById(mid)?.openChatRegisteredAt).isEqualTo(firstRegisteredAt)
        assertThat(f.meetups.findById(mid)?.openChatLink?.value).isEqualTo("https://open.kakao.com/o/b")
    }

    @Test
    fun `오픈채팅 링크가 https 아니면 400-05 다`() {
        val f = fixture()
        val created = f.service.create(hostId, validCreateRequest())
        val mid = MeetupId(created.meetupId)

        assertCode(MeetupExceptionCode.OPEN_CHAT_LINK_INVALID) {
            f.service.updateOpenChat(mid, hostId, MeetupOpenChatUpdateRequest("http://open.kakao.com/o/x"))
        }
    }

    @Test
    fun `없는 모임을 조회·수정하면 404 다`() {
        val f = fixture()
        assertCode(MeetupExceptionCode.MEETUP_NOT_FOUND) {
            f.service.update(MeetupId(999), hostId, MeetupUpdateRequest(title = "x"))
        }
    }

    // --- helpers ---

    private fun validCreateRequest(): MeetupCreateRequest =
        MeetupCreateRequest(
            category = MeetupCategory.CAREER.name,
            title = "신입 디자이너 포폴 모임",
            description = "같이 포폴을 리뷰해요",
            meetAt = meetAt,
            place = MeetupPlaceRequest(name = "세션장", address = "서울시 강남구", naverMapUrl = ""),
            placeDetail = "1층 로비",
            capacity = 4,
            representativeImageId = null,
        )

    private fun assertCode(
        code: core.application.community.meetup.application.exception.MeetupExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOf(BusinessException::class.java)
            .matches { (it as BusinessException).getCode().getCode() == code.code }
    }

    private data class Fixture(
        val meetups: FakeMeetupPersistencePort,
        val participants: FakeMeetupParticipantPersistencePort,
        val images: FakeImagePersistencePort,
        val clock: MutableClock,
        val service: MeetupCommandService,
        val pushCommand: FakeInboxNotificationPushCommandUseCase,
    )
}

// Shorthand alias so `assertCode(...)` references enum values with less verbose imports.
private typealias MeetupExceptionCode = core.application.community.meetup.application.exception.MeetupExceptionCode
