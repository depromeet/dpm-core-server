package core.entity.notification

import core.domain.notification.push.vo.InboxPushPolicy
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
 * 발송 작업 하나가 기기(푸시 토큰) 하나에 보낸 결과. 읽기와 쓰기는 모두 jOOQ 로 하고, 이 엔티티는 스키마 선언·검증과
 * jOOQ 클래스 생성에 쓴다.
 *
 * device_token_hash 는 토큰 원문의 SHA-256 이다. 토큰 원문은 이 테이블에 두지 않는다.
 * notification_token_id 는 요청을 보낼 때 쓴 토큰 등록 행의 ID 다. 등록 행이 지워져도 값을 남겨야 해서 연관으로 두지 않는다.
 * 외래키(inbox_push_delivery_id → inbox_push_deliveries, ON DELETE CASCADE)는 마이그레이션 SQL 에만 있다.
 */
@Entity
@Table(
    name = "inbox_push_delivery_devices",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_inbox_push_delivery_devices_delivery_token",
            columnNames = ["inbox_push_delivery_id", "device_token_hash"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_inbox_push_delivery_devices_status_receipt",
            columnList = "status, receipt_check_after",
        ),
    ],
)
class InboxPushDeliveryDeviceEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "inbox_push_delivery_device_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "inbox_push_delivery_id", nullable = false)
    val inboxPushDeliveryId: Long,
    @Column(name = "device_token_hash", nullable = false, length = 64)
    val deviceTokenHash: String,
    @Column(name = "notification_token_id", nullable = false)
    val notificationTokenId: Long,
    @Column(name = "status", nullable = false, length = 30)
    val status: String,
    @Column(name = "attempt_count", nullable = false)
    val attemptCount: Int,
    @Column(name = "ticket_id", nullable = true, length = InboxPushPolicy.MAX_TICKET_ID_LENGTH)
    val ticketId: String? = null,
    @Column(name = "error_code", nullable = true, length = 50)
    val errorCode: String? = null,
    @Column(name = "ticketed_at", nullable = true)
    val ticketedAt: Instant? = null,
    @Column(name = "receipt_check_after", nullable = true)
    val receiptCheckAfter: Instant? = null,
    @Column(name = "receipt_attempt_count", nullable = false)
    val receiptAttemptCount: Int,
    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
)
