package core.domain.community.meetup.aggregate

import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.community.meetup.vo.OpenChatLink
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import java.time.LocalDateTime

/**
 * 커뮤니티 모임.
 * 기수·세션 무관 전역 엔티티. 장소는 네이버 장소 검색 결과를 그대로 스냅샷([MeetupPlace]) 한다.
 *
 * - 상태 전이는 [MeetupStatus] 참조.
 * - 개설자는 생성 시 자동으로 participant 1건이 생성된다(application 레이어에서 트랜잭션 보장).
 * - soft delete 는 [deletedAt] 로 표기. 전체 취소는 [canceledAt] + status=CANCELED.
 * - 중복 알림 방지 플래그: [firstJoinNotifiedAt] (첫 참여), [openChatRegisteredAt] (오픈채팅 최초 등록),
 *   [reminderSentAt] (시작 1시간 전 리마인드).
 */
class Meetup(
    val id: MeetupId? = null,
    val hostMemberId: MemberId,
    val category: MeetupCategory,
    title: String,
    description: String,
    meetAt: LocalDateTime,
    place: MeetupPlace,
    placeDetail: String? = null,
    capacity: Int,
    representativeImageId: ImageId? = null,
    openChatLink: OpenChatLink? = null,
    openChatRegisteredAt: LocalDateTime? = null,
    status: MeetupStatus = MeetupStatus.OPEN,
    firstJoinNotifiedAt: LocalDateTime? = null,
    reminderSentAt: LocalDateTime? = null,
    createdAt: LocalDateTime? = null,
    updatedAt: LocalDateTime? = null,
    canceledAt: LocalDateTime? = null,
    deletedAt: LocalDateTime? = null,
    /**
     * Optimistic lock 버전. 매퍼에서 DB 엔티티로부터 복원되고 저장 시 그대로 전달된다.
     * 참여/취소/수정이 동시에 들어와 이미 커밋된 CANCELED 를 덮어쓰려 할 때
     * Hibernate 가 OptimisticLockException 을 던지도록 하기 위함.
     */
    val version: Long = 0,
) {
    var title: String = title
        private set
    var description: String = description
        private set
    var meetAt: LocalDateTime = meetAt
        private set
    var place: MeetupPlace = place
        private set
    var placeDetail: String? = placeDetail
        private set
    var capacity: Int = capacity
        private set
    var representativeImageId: ImageId? = representativeImageId
        private set
    var openChatLink: OpenChatLink? = openChatLink
        private set
    var openChatRegisteredAt: LocalDateTime? = openChatRegisteredAt
        private set
    var status: MeetupStatus = status
        private set
    var firstJoinNotifiedAt: LocalDateTime? = firstJoinNotifiedAt
        private set
    var reminderSentAt: LocalDateTime? = reminderSentAt
        private set
    var canceledAt: LocalDateTime? = canceledAt
        private set

    val createdAt: LocalDateTime? = createdAt
    val updatedAt: LocalDateTime? = updatedAt
    val deletedAt: LocalDateTime? = deletedAt

    init {
        require(title.isNotBlank()) { "모임명은 공백일 수 없습니다" }
        require(title.length in TITLE_MIN..TITLE_MAX) { "모임명은 $TITLE_MIN~$TITLE_MAX 자여야 합니다" }
        require(description.isNotBlank()) { "소개는 공백일 수 없습니다" }
        require(description.length in DESCRIPTION_MIN..DESCRIPTION_MAX) {
            "소개는 $DESCRIPTION_MIN~$DESCRIPTION_MAX 자여야 합니다"
        }
        require(capacity in CAPACITY_MIN..CAPACITY_MAX) { "인원은 $CAPACITY_MIN~$CAPACITY_MAX 명이어야 합니다" }
        require((placeDetail ?: "").length <= PLACE_DETAIL_MAX) {
            "상세 위치는 $PLACE_DETAIL_MAX 자 이내여야 합니다"
        }
    }

    fun isHost(memberId: MemberId): Boolean = hostMemberId == memberId

    fun isCanceled(): Boolean = status == MeetupStatus.CANCELED

    /**
     * 모임 수정. null 필드는 미변경. CLOSED/CANCELED 는 상위 서비스에서 거른다.
     * 변경이 발생했는지 트리거(일정/장소 알림) 발송용으로 반환.
     */
    fun update(
        title: String? = null,
        description: String? = null,
        meetAt: LocalDateTime? = null,
        place: MeetupPlace? = null,
        placeDetail: String? = null,
        capacity: Int? = null,
        representativeImageId: ImageId? = null,
        currentParticipantCount: Int,
    ): MeetupUpdateResult {
        val meetAtChanged = meetAt != null && meetAt != this.meetAt
        val placeChanged = place != null && place != this.place

        title?.let {
            require(it.isNotBlank() && it.length in TITLE_MIN..TITLE_MAX) {
                "모임명은 $TITLE_MIN~$TITLE_MAX 자여야 합니다"
            }
            this.title = it
        }
        description?.let {
            require(it.isNotBlank() && it.length in DESCRIPTION_MIN..DESCRIPTION_MAX) {
                "소개는 $DESCRIPTION_MIN~$DESCRIPTION_MAX 자여야 합니다"
            }
            this.description = it
        }
        capacity?.let {
            require(it in CAPACITY_MIN..CAPACITY_MAX) { "인원은 $CAPACITY_MIN~$CAPACITY_MAX 명이어야 합니다" }
            require(it >= currentParticipantCount) {
                "현재 참여 인원보다 적게 줄일 수 없습니다 (현재 $currentParticipantCount)"
            }
            this.capacity = it
        }
        placeDetail?.let {
            require(it.length <= PLACE_DETAIL_MAX) { "상세 위치는 $PLACE_DETAIL_MAX 자 이내여야 합니다" }
            this.placeDetail = it
        }
        place?.let { this.place = it }
        representativeImageId?.let { this.representativeImageId = it }
        meetAt?.let { this.meetAt = it }

        return MeetupUpdateResult(meetAtChanged = meetAtChanged, placeChanged = placeChanged)
    }

    /** 참여자 수에 따라 OPEN ↔ FULL 전이. CLOSED/CANCELED 는 변경하지 않는다. */
    fun recomputeCapacityStatus(currentParticipantCount: Int) {
        if (status == MeetupStatus.CANCELED || status == MeetupStatus.CLOSED) return
        status = if (currentParticipantCount >= capacity) MeetupStatus.FULL else MeetupStatus.OPEN
    }

    /** 전체 취소. 이미 종료·취소면 호출자가 거른다. */
    fun cancel(at: LocalDateTime) {
        check(status != MeetupStatus.CANCELED && status != MeetupStatus.CLOSED) { "이미 종료되거나 취소된 모임입니다" }
        status = MeetupStatus.CANCELED
        canceledAt = at
    }

    /** 모임 시작 시각이 지나 모임을 종료(CLOSED) 처리. 이미 CLOSED/CANCELED 면 변경하지 않는다. */
    fun close() {
        if (status == MeetupStatus.CANCELED || status == MeetupStatus.CLOSED) return
        status = MeetupStatus.CLOSED
    }

    /**
     * 오픈채팅 링크 등록·수정. [registeredAt] 은 **최초 등록 시점**에만 세팅된다(중복 방지 플래그).
     * 반환값 true ⇒ 최초 등록(알림 발송 트리거). false ⇒ 수정(알림 미발송).
     */
    fun setOpenChat(
        link: OpenChatLink,
        registeredAt: LocalDateTime,
    ): Boolean {
        val firstTime = openChatRegisteredAt == null
        openChatLink = link
        if (firstTime) openChatRegisteredAt = registeredAt
        return firstTime
    }

    /** 첫 참여 알림을 내보냈음을 표시(중복 방지). */
    fun markFirstJoinNotified(at: LocalDateTime) {
        if (firstJoinNotifiedAt == null) firstJoinNotifiedAt = at
    }

    /** 첫 참여 알림 발송 가능 여부(최초 참여 & 아직 미발송). */
    fun shouldNotifyFirstJoin(): Boolean = firstJoinNotifiedAt == null

    /** 시작 1시간 전 리마인드 발송 완료 플래그 세팅(중복 방지). */
    fun markReminderSent(at: LocalDateTime) {
        if (reminderSentAt == null) reminderSentAt = at
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Meetup) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String = "Meetup(id=$id, hostMemberId=$hostMemberId, category=$category, status=$status)"

    companion object {
        const val TITLE_MIN = 1
        const val TITLE_MAX = 20
        const val DESCRIPTION_MIN = 1
        const val DESCRIPTION_MAX = 500
        const val CAPACITY_MIN = 2
        const val CAPACITY_MAX = 20
        const val PLACE_DETAIL_MAX = 200

        /** 개설. 상태는 OPEN, 생성 시각·수정 시각은 호출자가 넣는다. */
        fun create(
            hostMemberId: MemberId,
            category: MeetupCategory,
            title: String,
            description: String,
            meetAt: LocalDateTime,
            place: MeetupPlace,
            placeDetail: String?,
            capacity: Int,
            representativeImageId: ImageId?,
            now: LocalDateTime,
        ): Meetup =
            Meetup(
                hostMemberId = hostMemberId,
                category = category,
                title = title,
                description = description,
                meetAt = meetAt,
                place = place,
                placeDetail = placeDetail,
                capacity = capacity,
                representativeImageId = representativeImageId,
                status = MeetupStatus.OPEN,
                createdAt = now,
                updatedAt = now,
            )
    }
}

/** Meetup.update 가 알림 트리거를 돌려주기 위한 보조. */
data class MeetupUpdateResult(
    val meetAtChanged: Boolean,
    val placeChanged: Boolean,
) {
    val requiresChangeNotification: Boolean
        get() = meetAtChanged || placeChanged
}
