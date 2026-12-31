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
 * 알림함 알림 한 건의 OS 푸시 발송 작업. 읽기와 쓰기는 모두 jOOQ 로 하므로 이 엔티티는 스키마 선언·검증(ddl-auto validate)과
 * jOOQ 클래스 생성에 쓴다. 유일 제약과 인덱스는 마이그레이션 SQL 과 같게 선언한다.
 *
 * 외래키(inbox_notification_id → inbox_notifications, ON DELETE CASCADE)는 마이그레이션 SQL 에만 있다.
 * 엔티티로 만든 스키마에는 없으므로 삭제 연쇄에 기대는 동작은 배포용 SQL 로 만든 스키마에서 검증한다.
 */
@Entity
@Table(
    name = "inbox_push_deliveries",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_inbox_push_deliveries_notification",
            columnNames = ["inbox_notification_id"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_inbox_push_deliveries_status_next_attempt",
            columnList = "status, next_attempt_at",
        ),
    ],
)
class InboxPushDeliveryEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inbox_push_delivery_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "inbox_notification_id", nullable = false)
    val inboxNotificationId: Long,
    @Column(name = "status", nullable = false, length = 20)
    val status: String,
    @Column(name = "valid_until", nullable = false)
    val validUntil: Instant,
    @Column(name = "next_attempt_at", nullable = false)
    val nextAttemptAt: Instant,
    @Column(name = "attempt_count", nullable = false)
    val attemptCount: Int,
    @Column(name = "claim_token", nullable = true, length = 36)
    val claimToken: String? = null,
    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
)
