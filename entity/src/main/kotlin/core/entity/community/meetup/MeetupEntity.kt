package core.entity.community.meetup

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.LocalDateTime

/**
 * 커뮤니티 모임 JPA 엔티티 (table: community_meetups).
 * 컬럼은 마이그레이션 SQL 과 정확히 일치한다.
 * 도메인 변환은 [core.persistence.community.meetup.mapper.MeetupEntityMapper] 참조.
 */
@Entity
@Table(
    name = "community_meetups",
    indexes = [
        Index(name = "idx_meetup_active", columnList = "status, deleted_at, meet_at"),
        Index(name = "idx_meetup_host", columnList = "host_member_id, deleted_at"),
        Index(
            name = "idx_meetup_reminder_pending",
            columnList = "status, deleted_at, meet_at, reminder_sent_at",
        ),
    ],
)
class MeetupEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "community_meetup_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "host_member_id", nullable = false)
    val hostMemberId: Long,
    @Column(name = "category", nullable = false, length = 50)
    val category: String,
    @Column(name = "title", nullable = false, length = 50)
    val title: String,
    @Column(name = "description", nullable = false, length = 1000)
    val description: String,
    @Column(name = "meet_at", nullable = false)
    val meetAt: LocalDateTime,
    @Column(name = "place_name", nullable = false, length = 200)
    val placeName: String,
    @Column(name = "place_address", nullable = false, length = 300)
    val placeAddress: String,
    @Column(name = "place_naver_map_url", nullable = false, length = 500)
    val placeNaverMapUrl: String,
    @Column(name = "place_detail", nullable = true, length = 200)
    val placeDetail: String? = null,
    @Column(name = "capacity", nullable = false)
    val capacity: Int,
    @Column(name = "representative_image_id", nullable = true)
    val representativeImageId: Long? = null,
    @Column(name = "open_chat_link", nullable = true, length = 500)
    val openChatLink: String? = null,
    @Column(name = "open_chat_registered_at", nullable = true)
    val openChatRegisteredAt: LocalDateTime? = null,
    @Column(name = "status", nullable = false, length = 30)
    val status: String,
    @Column(name = "canceled_at", nullable = true)
    val canceledAt: LocalDateTime? = null,
    @Column(name = "first_join_notified_at", nullable = true)
    val firstJoinNotifiedAt: LocalDateTime? = null,
    @Column(name = "reminder_sent_at", nullable = true)
    val reminderSentAt: LocalDateTime? = null,
    // Optimistic lock. 참여/취소/수정 레이스로 이미 커밋된 CANCELED 가 덮이지 않도록 보호한다.
    // Hibernate 가 UPDATE 때 version 을 증가시켜야 하므로 var 로 선언한다(다른 필드는 매퍼로만 재구성).
    @Version
    @Column(name = "version", nullable = false)
    var version: Long = 0,
    @Column(name = "created_at", nullable = false)
    val createdAt: LocalDateTime,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: LocalDateTime,
    @Column(name = "deleted_at", nullable = true)
    val deletedAt: LocalDateTime? = null,
)
