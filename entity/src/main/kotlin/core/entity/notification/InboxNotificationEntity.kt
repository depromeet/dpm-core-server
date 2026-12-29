package core.entity.notification

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 회원별 알림함 한 행. 읽기와 쓰기는 모두 jOOQ 로 하므로 이 엔티티는 스키마 선언·검증(ddl-auto validate)과
 * jOOQ 클래스 생성에 쓴다. 제약과 인덱스는 마이그레이션 SQL 과 같게 선언해 통합 테스트(ddl-auto=create)에서도 재현한다.
 * 물리 FK 는 걸지 않는다. recipient_member_id 는 members.member_id 논리 참조이며 회원을 완전히 삭제할 때 함께 지운다.
 */
@Entity
@Table(
    name = "inbox_notifications",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_inbox_notifications_recipient_area_dedup",
            columnNames = ["recipient_member_id", "area", "dedup_key"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_inbox_notifications_recipient_area_occurred",
            columnList = "recipient_member_id, area, occurred_at",
        ),
    ],
)
class InboxNotificationEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inbox_notification_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "recipient_member_id", nullable = false)
    val recipientMemberId: Long,
    @Column(name = "area", nullable = false, length = 30)
    val area: String,
    @Column(name = "type", nullable = false, length = 50)
    val type: String,
    @Column(name = "category", nullable = false, length = 20)
    val category: String,
    @Column(name = "target_type", nullable = false, length = 50)
    val targetType: String,
    @Column(name = "target_id", nullable = false)
    val targetId: Long,
    @Column(name = "title", nullable = false, length = 100)
    val title: String,
    @Column(name = "body", nullable = false, length = 500)
    val body: String,
    @Column(name = "payload", nullable = true, length = 2000)
    val payload: String? = null,
    @Column(name = "dedup_key", nullable = false, length = 150)
    val dedupKey: String,
    @Column(name = "push_requested", nullable = false)
    val pushRequested: Boolean,
    @Column(name = "occurred_at", nullable = false)
    val occurredAt: Instant,
    @Column(name = "read_at", nullable = true)
    val readAt: Instant? = null,
    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
)
