package core.entity.coffeeChat.review

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

/**
 * 후기 한 건에서 고른 키워드 한 개. 만난 후기에만 있고 노쇼 접수에는 없다.
 * 읽기와 쓰기는 jOOQ 로 하며 이 엔티티는 스키마 선언·검증과 jOOQ 클래스 생성에 쓴다.
 *
 * 운영 DB 에는 coffee_chat_review_id 에 후기 테이블 외래키가 걸려 있다(ON DELETE CASCADE 아님).
 * 후기를 지울 때는 애플리케이션이 키워드를 먼저 지운다.
 */
@Entity
@Table(
    name = "coffee_chat_review_keywords",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_review_keywords_review_keyword",
            columnNames = ["coffee_chat_review_id", "keyword"],
        ),
    ],
)
class CoffeeChatReviewKeywordEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_review_keyword_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "coffee_chat_review_id", nullable = false, updatable = false)
    val reviewId: Long,
    @Column(name = "keyword", nullable = false, length = 30, updatable = false)
    val keyword: String,
)
