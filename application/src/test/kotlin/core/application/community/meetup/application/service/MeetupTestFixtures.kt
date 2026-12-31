package core.application.community.meetup.application.service

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.port.outbound.MyMeetupsCount
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupParticipantId
import core.domain.image.aggregate.Image
import core.domain.image.enums.ImageContentType
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushOptions
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 모임 서비스 테스트용 Fake 포트.
 * JPA 없이 메모리 저장소로 동작하며, UNIQUE 제약과 활성 참여자 관리를 포함한다.
 */
class FakeMeetupPersistencePort : MeetupPersistencePort {
    private val idSeq = AtomicLong(0)
    val store: MutableMap<Long, Meetup> = ConcurrentHashMap()

    /** 비관적 락 조회가 몇 번 호출됐는지 — 테스트에서 락 경로가 실제로 사용되는지 검증용. */
    var findByIdForUpdateCalls: Int = 0
        private set

    /** 조건부 UPDATE 로 세팅된 리마인더 플래그 성공 횟수 (멱등성 검증용). */
    var tryMarkReminderSentCalls: Int = 0
        private set

    override fun save(meetup: Meetup): Meetup {
        val id = meetup.id?.value ?: idSeq.incrementAndGet()
        val saved =
            Meetup(
                id = MeetupId(id),
                hostMemberId = meetup.hostMemberId,
                category = meetup.category,
                title = meetup.title,
                description = meetup.description,
                meetAt = meetup.meetAt,
                place = meetup.place,
                placeDetail = meetup.placeDetail,
                capacity = meetup.capacity,
                representativeImageId = meetup.representativeImageId,
                openChatLink = meetup.openChatLink,
                openChatRegisteredAt = meetup.openChatRegisteredAt,
                status = meetup.status,
                firstJoinNotifiedAt = meetup.firstJoinNotifiedAt,
                reminderSentAt = meetup.reminderSentAt,
                createdAt = meetup.createdAt,
                updatedAt = meetup.updatedAt,
                canceledAt = meetup.canceledAt,
                deletedAt = meetup.deletedAt,
            )
        store[id] = saved
        return saved
    }

    override fun findById(meetupId: MeetupId): Meetup? = store[meetupId.value]?.takeIf { it.deletedAt == null }

    override fun findAllById(meetupIds: Collection<MeetupId>): List<Meetup> {
        val set = meetupIds.toSet()
        return store.values.filter { it.id in set && it.deletedAt == null }
    }

    override fun findByIdForUpdate(meetupId: MeetupId): Meetup? {
        findByIdForUpdateCalls += 1
        return findById(meetupId)
    }

    override fun tryMarkReminderSent(
        meetupId: MeetupId,
        now: LocalDateTime,
    ): Boolean {
        val meetup = store[meetupId.value] ?: return false
        if (meetup.deletedAt != null) return false
        if (meetup.reminderSentAt != null) return false
        meetup.markReminderSent(now)
        store[meetupId.value] = meetup
        tryMarkReminderSentCalls += 1
        return true
    }

    override fun findActive(
        category: MeetupCategory?,
        activeStatuses: Set<MeetupStatus>,
    ): List<Meetup> =
        store.values
            .filter { it.deletedAt == null && it.status in activeStatuses }
            .filter { category == null || it.category == category }
            .sortedWith(compareBy({ it.meetAt }, { it.id?.value ?: 0 }))

    override fun findMyMeetups(
        memberId: core.domain.member.vo.MemberId,
        includeHosted: Boolean,
        includeJoined: Boolean,
        statuses: Set<MeetupStatus>,
    ): List<Meetup> {
        if (!includeHosted && !includeJoined) return emptyList()
        return store.values.filter {
            it.deletedAt == null && it.status in statuses &&
                (
                    (includeHosted && it.hostMemberId == memberId) ||
                        (includeJoined && FakeMeetupParticipantPersistencePort.staticJoined(it.id, memberId))
                )
        }.sortedBy { it.meetAt }
    }

    override fun countMyMeetups(
        memberId: core.domain.member.vo.MemberId,
        upcomingStatuses: Set<MeetupStatus>,
        pastStatuses: Set<MeetupStatus>,
    ): MyMeetupsCount =
        MyMeetupsCount(
            upcomingCount =
                store.values.count {
                    it.deletedAt == null && it.status in upcomingStatuses &&
                        (
                            it.hostMemberId == memberId ||
                                FakeMeetupParticipantPersistencePort.staticJoined(it.id, memberId)
                        )
                },
            pastCount =
                store.values.count {
                    it.deletedAt == null && it.status in pastStatuses &&
                        (
                            it.hostMemberId == memberId ||
                                FakeMeetupParticipantPersistencePort.staticJoined(it.id, memberId)
                        )
                },
        )

    override fun findDueForClose(
        now: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup> = store.values.filter { it.deletedAt == null && it.status in liveStatuses && it.meetAt <= now }

    override fun findDueForReminder(
        from: LocalDateTime,
        to: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup> =
        store.values.filter {
            it.deletedAt == null &&
                it.status in liveStatuses &&
                !it.meetAt.isBefore(from) &&
                !it.meetAt.isAfter(to) &&
                it.reminderSentAt == null
        }
}

class FakeMeetupParticipantPersistencePort : MeetupParticipantPersistencePort {
    val store: MutableMap<Long, MeetupParticipant> = ConcurrentHashMap()
    private val idSeq = AtomicLong(0)

    init {
        registered = this
    }

    override fun save(participant: MeetupParticipant): MeetupParticipant {
        val id = participant.id?.value ?: idSeq.incrementAndGet()
        // UNIQUE (meetupId, memberId, canceledAt) 모방
        val duplicate =
            store.values.any {
                it.id?.value != id &&
                    it.meetupId == participant.meetupId &&
                    it.memberId == participant.memberId &&
                    it.canceledAt == participant.canceledAt
            }
        if (duplicate) throw org.springframework.dao.DataIntegrityViolationException("UNIQUE 충돌")
        val saved =
            MeetupParticipant(
                id = MeetupParticipantId(id),
                meetupId = participant.meetupId,
                memberId = participant.memberId,
                joinedAt = participant.joinedAt,
                canceledAt = participant.canceledAt,
            )
        store[id] = saved
        return saved
    }

    override fun findActiveByMeetupId(meetupId: MeetupId): List<MeetupParticipant> =
        store.values.filter { it.meetupId == meetupId && it.canceledAt == null }
            .sortedWith(compareBy({ it.joinedAt }, { it.id?.value ?: 0 }))

    override fun findActiveByMeetupIds(meetupIds: Collection<MeetupId>): List<MeetupParticipant> {
        val set = meetupIds.toSet()
        return store.values.filter { it.meetupId in set && it.canceledAt == null }
    }

    override fun findActiveByMeetupIdAndMemberId(
        meetupId: MeetupId,
        memberId: MemberId,
    ): MeetupParticipant? =
        store.values.firstOrNull { it.meetupId == meetupId && it.memberId == memberId && it.canceledAt == null }

    override fun countActive(meetupId: MeetupId): Int =
        store.values.count {
            it.meetupId == meetupId && it.canceledAt == null
        }

    override fun countActiveByMeetupIds(meetupIds: Collection<MeetupId>): Map<MeetupId, Int> =
        meetupIds.associateWith { id -> store.values.count { it.meetupId == id && it.canceledAt == null } }

    override fun findJoinedMeetupIds(
        memberId: MemberId,
        meetupIds: Collection<MeetupId>,
    ): Set<MeetupId> {
        val set = meetupIds.toSet()
        return store.values
            .filter { it.memberId == memberId && it.canceledAt == null && it.meetupId in set }
            .map { it.meetupId }
            .toSet()
    }

    companion object {
        /** Query 서비스에서 cross reference 하기 위한 static 핸들. */
        private var registered: FakeMeetupParticipantPersistencePort? = null

        fun staticJoined(
            meetupId: MeetupId?,
            memberId: MemberId,
        ): Boolean =
            meetupId != null &&
                registered?.store?.values?.any {
                    it.meetupId == meetupId && it.memberId == memberId && it.canceledAt == null
                } == true
    }
}

/**
 * 테스트용 알림함·푸시 발송 수집기. 공통 모듈 호출을 기록만 하고 실제 발송은 하지 않는다.
 */
class FakeInboxNotificationPushCommandUseCase : InboxNotificationPushCommandUseCase {
    data class Recorded(
        val recipientIds: List<MemberId>,
        val notification: InboxNotificationDraft,
        val push: InboxPushOptions,
    )

    val records: MutableList<Recorded> = mutableListOf()

    override fun recordWithPush(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        records += Recorded(listOf(recipientId), notification, push)
    }

    override fun recordAllWithPush(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        records += Recorded(recipientIds.toList(), notification, push)
    }

    fun single(typeCode: String): Recorded = records.single { it.notification.type == typeCode }

    fun allOf(typeCode: String): List<Recorded> = records.filter { it.notification.type == typeCode }

    fun clear() {
        records.clear()
    }
}

class FakeImagePersistencePort : ImagePersistencePort {
    val store: MutableMap<Long, Image> = mutableMapOf()

    override fun findById(imageId: ImageId): Image? = store[imageId.value]

    override fun findAllByIds(imageIds: List<ImageId>): List<Image> = imageIds.mapNotNull { store[it.value] }

    fun seed(
        imageId: Long,
        ownerMemberId: MemberId,
    ): Image {
        val image =
            Image(
                id = ImageId(imageId),
                ownerMemberId = ownerMemberId,
                objectKey = "images/$imageId",
                contentType = ImageContentType.JPEG,
                size = 1024L,
                createdAt = Instant.now(),
            )
        store[imageId] = image
        return image
    }
}
