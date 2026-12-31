package core.entity.coffeeChat.review

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 확정된 약속(커피챗 신청)에 참여자 한 명이 남긴 후기 또는 노쇼 접수 한 건. 한 번 저장하면 고치지 않는다.
 * 읽기와 쓰기는 jOOQ 로 하며 이 엔티티는 스키마 선언·검증(ddl-auto validate)과 jOOQ 클래스 생성에 쓴다.
 * 유니크는 마이그레이션 SQL 과 같게 선언해 통합 테스트(ddl-auto=create)에서도 재현한다.
 *
 * 운영 DB 에는 coffee_chat_request_id 에 신청 테이블 외래키가 걸려 있다(ON DELETE CASCADE 아님).
 * 신청을 지울 때는 애플리케이션이 후기를 먼저 지운다. writer_member_id 는 그 신청의 두 당사자 중 한 명이라
 * 회원 외래키를 따로 걸지 않는다(신청의 회차 테이블과 같은 방식).
 * 고른 키워드는 [CoffeeChatReviewKeywordEntity] 에 한 행씩 둔다.
 */
@Entity
@Table(
    name = "coffee_chat_reviews",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_reviews_request_writer",
            columnNames = ["coffee_chat_request_id", "writer_member_id"],
        ),
    ],
)
class CoffeeChatReviewEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_review_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "coffee_chat_request_id", nullable = false, updatable = false)
    val requestId: Long,
    @Column(name = "writer_member_id", nullable = false, updatable = false)
    val writerMemberId: Long,
    @Column(name = "writer_is_test_account", nullable = false, updatable = false)
    val writerIsTestAccount: Boolean,
    @Column(name = "review_type", nullable = false, length = 20, updatable = false)
    val reviewType: String,
    @Column(name = "comment_text", nullable = true, length = 300, updatable = false)
    val commentText: String? = null,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
)
