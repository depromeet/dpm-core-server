package core.application.community.meetup.application.scheduler

import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.application.community.meetup.application.service.FakeMeetupParticipantPersistencePort
import core.application.community.meetup.application.service.FakeMeetupPersistencePort
import core.application.community.meetup.application.service.RecordingEventPublisher
import core.application.support.MutableClock
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.event.MeetupNotificationEvent
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class MeetupReminderSchedulerTest {
    private val fixedInstant = Instant.parse("2027-02-01T09:00:00Z")
    private val now = LocalDateTime.ofInstant(fixedInstant, ZoneOffset.UTC)
    private val hostId = MemberId(1)

    private fun newMeetup(
        meetAt: LocalDateTime,
        reminderSentAt: LocalDateTime? = null,
    ): Meetup =
        Meetup(
            hostMemberId = hostId,
            category = MeetupCategory.CAREER,
            title = "리마인드 모임",
            description = "d",
            meetAt = meetAt,
            place = MeetupPlace("곳", "주소", ""),
            capacity = 4,
            reminderSentAt = reminderSentAt,
            createdAt = now,
            updatedAt = now,
        )

    private data class Env(
        val meetups: FakeMeetupPersistencePort,
        val participants: FakeMeetupParticipantPersistencePort,
        val publisher: RecordingEventPublisher,
        val scheduler: MeetupReminderScheduler,
    )

    private fun env(): Env {
        val meetups = FakeMeetupPersistencePort()
        val participants = FakeMeetupParticipantPersistencePort()
        val publisher = RecordingEventPublisher()
        val processor =
            MeetupReminderProcessor(
                meetupPersistencePort = meetups,
                participantPersistencePort = participants,
                notificationDispatcher = MeetupNotificationDispatcher(publisher),
            )
        val scheduler =
            MeetupReminderScheduler(
                meetupPersistencePort = meetups,
                processor = processor,
                clock = MutableClock(fixedInstant),
            )
        return Env(meetups, participants, publisher, scheduler)
    }

    @Test
    fun `60분 뒤 시작하는 모임은 리마인드 발송 대상이다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.plusMinutes(60)))
        val mid = saved.id ?: error("no id")
        e.participants.save(MeetupParticipant.create(mid, hostId, now))
        e.participants.save(MeetupParticipant.create(mid, MemberId(2), now))

        e.scheduler.run()

        val event = e.publisher.firstEventOrNull<MeetupNotificationEvent.UpcomingReminder>()
        assertThat(event).isNotNull
        assertThat(event?.recipientMemberIds).containsExactlyInAnyOrder(hostId.value, 2L)
        assertThat(e.meetups.findById(mid)?.reminderSentAt).isNotNull
    }

    @Test
    fun `창의 하한(55분 뒤) 모임도 리마인드 대상이다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.plusMinutes(55)))
        val mid = saved.id ?: error("no id")
        e.participants.save(MeetupParticipant.create(mid, hostId, now))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).hasSize(1)
    }

    @Test
    fun `창의 상한(65분 뒤) 모임도 리마인드 대상이다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.plusMinutes(65)))
        val mid = saved.id ?: error("no id")
        e.participants.save(MeetupParticipant.create(mid, hostId, now))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).hasSize(1)
    }

    @Test
    fun `창의 하한 미만(30분 뒤) 모임은 리마인드 대상이 아니다`() {
        val e = env()
        e.meetups.save(newMeetup(meetAt = now.plusMinutes(30)))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).isEmpty()
    }

    @Test
    fun `창의 상한 초과(2시간 뒤) 모임은 리마인드 대상이 아니다`() {
        val e = env()
        e.meetups.save(newMeetup(meetAt = now.plusHours(2)))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).isEmpty()
    }

    @Test
    fun `이미 리마인드가 발송된 모임은 재발송하지 않는다`() {
        val e = env()
        e.meetups.save(newMeetup(meetAt = now.plusMinutes(60), reminderSentAt = now.minusMinutes(10)))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).isEmpty()
    }

    @Test
    fun `과거 모임은 리마인드 대상이 아니다`() {
        val e = env()
        e.meetups.save(newMeetup(meetAt = now.minusMinutes(10)))

        e.scheduler.run()

        assertThat(e.publisher.allEventsOf<MeetupNotificationEvent.UpcomingReminder>()).isEmpty()
    }
}
