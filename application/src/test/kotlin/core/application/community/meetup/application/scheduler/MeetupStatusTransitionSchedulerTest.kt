package core.application.community.meetup.application.scheduler

import core.application.community.meetup.application.service.FakeMeetupPersistencePort
import core.application.support.MutableClock
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class MeetupStatusTransitionSchedulerTest {
    private val fixedInstant = Instant.parse("2027-02-01T09:00:00Z")
    private val now = LocalDateTime.ofInstant(fixedInstant, ZoneOffset.UTC)

    private fun newMeetup(
        meetAt: LocalDateTime,
        status: MeetupStatus,
    ): Meetup =
        Meetup(
            hostMemberId = MemberId(1),
            category = MeetupCategory.CAREER,
            title = "상태 전환 모임",
            description = "d",
            meetAt = meetAt,
            place = MeetupPlace("곳", "주소", ""),
            capacity = 4,
            status = status,
            createdAt = now,
            updatedAt = now,
        )

    private data class Env(
        val meetups: FakeMeetupPersistencePort,
        val scheduler: MeetupStatusTransitionScheduler,
    )

    private fun env(): Env {
        val meetups = FakeMeetupPersistencePort()
        val processor = MeetupStatusTransitionProcessor(meetupPersistencePort = meetups)
        val scheduler =
            MeetupStatusTransitionScheduler(
                meetupPersistencePort = meetups,
                processor = processor,
                clock = MutableClock(fixedInstant),
            )
        return Env(meetups, scheduler)
    }

    @Test
    fun `meetAt 이 지난 OPEN 모임은 CLOSED 로 전환된다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.minusMinutes(5), status = MeetupStatus.OPEN))
        val mid = saved.id ?: error("no id")

        e.scheduler.run()

        assertThat(e.meetups.findById(mid)?.status).isEqualTo(MeetupStatus.CLOSED)
    }

    @Test
    fun `meetAt 이 지난 FULL 모임도 CLOSED 로 전환된다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.minusMinutes(1), status = MeetupStatus.FULL))
        val mid = saved.id ?: error("no id")

        e.scheduler.run()

        assertThat(e.meetups.findById(mid)?.status).isEqualTo(MeetupStatus.CLOSED)
    }

    @Test
    fun `미래 모임은 전환하지 않는다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.plusHours(2), status = MeetupStatus.OPEN))
        val mid = saved.id ?: error("no id")

        e.scheduler.run()

        assertThat(e.meetups.findById(mid)?.status).isEqualTo(MeetupStatus.OPEN)
    }

    @Test
    fun `이미 CANCELED 상태인 모임은 상태를 바꾸지 않는다`() {
        val e = env()
        val saved = e.meetups.save(newMeetup(meetAt = now.minusMinutes(5), status = MeetupStatus.CANCELED))
        val mid = saved.id ?: error("no id")

        e.scheduler.run()

        assertThat(e.meetups.findById(mid)?.status).isEqualTo(MeetupStatus.CANCELED)
    }
}
