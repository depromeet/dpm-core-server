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
 * 한 신청 안에서 오간 일정 제안 한 회차. 최초 신청이 1회차이고 되제안마다 한 행씩 늘어난다.
 * 읽기와 쓰기는 jOOQ 로 하며 이 엔티티는 스키마 선언·검증과 jOOQ 클래스 생성에 쓴다.
 *
 * 운영 DB 에는 coffee_chat_request_id 에 신청 테이블 외래키가 걸려 있다(ON DELETE CASCADE 아님).
 * 신청을 지울 때는 애플리케이션이 회차를 먼저 지운다. 제안자·응답자는 그 신청의 두 당사자라 회원 외래키를 따로 걸지 않는다.
 */
@Entity
@Table(
    name = "coffee_chat_request_rounds",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_request_rounds_request_round",
            columnNames = ["coffee_chat_request_id", "round_no"],
        ),
    ],
)
class CoffeeChatRequestRoundEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_request_round_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "coffee_chat_request_id", nullable = false, updatable = false)
    val requestId: Long,
    @Column(name = "round_no", nullable = false, updatable = false)
    val roundNo: Int,
    @Column(name = "proposer_member_id", nullable = false, updatable = false)
    val proposerMemberId: Long,
    @Column(name = "responder_member_id", nullable = false, updatable = false)
    val responderMemberId: Long,
    @Column(name = "first_proposed_at", nullable = false, updatable = false)
    val firstProposedAt: Instant,
    @Column(name = "second_proposed_at", nullable = false, updatable = false)
    val secondProposedAt: Instant,
    @Column(name = "response_due_at", nullable = false, updatable = false)
    val responseDueAt: Instant,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
)
