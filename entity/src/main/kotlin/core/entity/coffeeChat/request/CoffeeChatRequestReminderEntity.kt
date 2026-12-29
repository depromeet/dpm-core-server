package core.entity.coffeeChat.request

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 커피챗 신청의 안내·리마인드 처리 기록. (신청, 회차, 종류)마다 한 행이며, 행이 있으면 그 회차의 그 안내는 이미 처리한 것이다.
 * 읽기와 쓰기는 jOOQ 로 하며 이 엔티티는 스키마 선언·검증과 jOOQ 클래스 생성에 쓴다.
 *
 * 종류(kind): NO_RESPONSE_NOTICE, NUDGE, RESPONSE_REMINDER, MEETING_EVE, MEETING_DAY.
 * 직접 콕 찌르기(NUDGE)의 processed_at 은 찌른 시각이고, 그 뒤 24시간 동안 자동 응답 리마인드를 막는 기준이다.
 *
 * 운영 DB 에는 coffee_chat_request_id 에 신청 테이블 외래키가 걸려 있다(ON DELETE CASCADE 아님).
 * 신청을 지울 때는 애플리케이션이 이 기록을 먼저 지운다.
 */
@Entity
@Table(
    name = "coffee_chat_request_reminders",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_request_reminders_request_round_kind",
            columnNames = ["coffee_chat_request_id", "round_no", "kind"],
        ),
    ],
)
class CoffeeChatRequestReminderEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_request_reminder_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "coffee_chat_request_id", nullable = false, updatable = false)
    val requestId: Long,
    @Column(name = "round_no", nullable = false, updatable = false)
    val roundNo: Int,
    @Column(name = "kind", nullable = false, updatable = false, length = 30)
    val kind: String,
    @Column(name = "processed_at", nullable = false, updatable = false)
    val processedAt: Instant,
)
