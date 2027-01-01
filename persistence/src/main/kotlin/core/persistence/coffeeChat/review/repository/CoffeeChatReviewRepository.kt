package core.persistence.coffeeChat.review.repository

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.port.outbound.CoffeeChatReviewPersistencePort
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.coffeeChat.review.vo.CoffeeChatReviewId
import core.domain.member.vo.MemberId
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEWS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEW_KEYWORDS
import org.jooq.exception.IntegrityConstraintViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 커피챗 후기 저장소. 읽기와 쓰기를 모두 jOOQ 로 하고, 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 읽고 쓴다.
 *
 * 조회에는 트랜잭션 선언을 붙이지 않는다. 호출자의 트랜잭션(두 회원 행을 잠근 READ_COMMITTED 트랜잭션)에 그대로 참여해
 * 잠금 뒤에 커밋된 최신 후기를 읽어야 하기 때문이다. 저장은 트랜잭션 없이는 실행되지 않는다.
 *
 * 후기를 고치거나 지우는 메서드는 없다. 회원 영구 삭제 때의 삭제는 [deleteCoffeeChatReviewsOfRequests] 가 한다.
 */
@Repository
class CoffeeChatReviewRepository(
    private val dsl: DSLContext,
) : CoffeeChatReviewPersistencePort {
    /**
     * 후기 한 행을 넣고 고른 키워드를 한 행씩 넣는다.
     *
     * (신청, 작성자) 유니크 키에 걸리면 아무것도 넣지 않고 null 을 돌려준다. MySQL 은 중복 키 오류가 난 문장만 되돌리고
     * 트랜잭션은 그대로 두며, 예외를 이 메서드 안에서 받으므로 호출자의 트랜잭션이 롤백 전용으로 바뀌지 않는다.
     * 중복 키가 아닌 무결성 오류(없는 신청을 가리키는 외래키 위반 등)는 그대로 던진다. INSERT IGNORE 는 그런 오류까지
     * 삼켜서 쓰지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun save(review: CoffeeChatReview): CoffeeChatReview? {
        val reviewId =
            try {
                dsl
                    .insertInto(COFFEE_CHAT_REVIEWS)
                    .set(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REQUEST_ID, review.requestId.value)
                    .set(COFFEE_CHAT_REVIEWS.WRITER_MEMBER_ID, review.writerId.value)
                    .set(COFFEE_CHAT_REVIEWS.WRITER_IS_TEST_ACCOUNT, review.writerIsTestAccount)
                    .set(COFFEE_CHAT_REVIEWS.REVIEW_TYPE, review.content.type.name)
                    .set(COFFEE_CHAT_REVIEWS.COMMENT_TEXT, review.content.comment)
                    .set(COFFEE_CHAT_REVIEWS.CREATED_AT, review.writtenAt.toUtc())
                    .returningResult(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID)
                    .fetchOne(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID)
            } catch (e: IntegrityConstraintViolationException) {
                if (e.isDuplicateKey()) return null
                throw e
            }
        requireNotNull(reviewId) { "coffee chat review id was not generated" }
        review.content.keywords.forEach { keyword ->
            dsl
                .insertInto(COFFEE_CHAT_REVIEW_KEYWORDS)
                .set(COFFEE_CHAT_REVIEW_KEYWORDS.COFFEE_CHAT_REVIEW_ID, reviewId)
                .set(COFFEE_CHAT_REVIEW_KEYWORDS.KEYWORD, keyword.name)
                .execute()
        }
        return review.withId(CoffeeChatReviewId(reviewId))
    }

    override fun findAllByRequestId(requestId: CoffeeChatRequestId): List<CoffeeChatReview> {
        val reviews =
            dsl
                .selectFrom(COFFEE_CHAT_REVIEWS)
                .where(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REQUEST_ID.eq(requestId.value))
                .fetch()
        if (reviews.isEmpty()) return emptyList()
        val keywordsByReviewId =
            dsl
                .select(COFFEE_CHAT_REVIEW_KEYWORDS.COFFEE_CHAT_REVIEW_ID, COFFEE_CHAT_REVIEW_KEYWORDS.KEYWORD)
                .from(COFFEE_CHAT_REVIEW_KEYWORDS)
                .where(
                    COFFEE_CHAT_REVIEW_KEYWORDS.COFFEE_CHAT_REVIEW_ID.`in`(
                        reviews.map { it.coffeeChatReviewId },
                    ),
                )
                .fetchGroups(
                    { requireNotNull(it.value1()) },
                    { CoffeeChatReviewKeyword.valueOf(requireNotNull(it.value2())) },
                )
        return reviews.map { row ->
            val reviewId = requireNotNull(row.coffeeChatReviewId)
            CoffeeChatReview.restore(
                id = CoffeeChatReviewId(reviewId),
                requestId = CoffeeChatRequestId(requireNotNull(row.coffeeChatRequestId)),
                writerId = MemberId(requireNotNull(row.writerMemberId)),
                writerIsTestAccount = requireNotNull(row.writerIsTestAccount),
                content =
                    CoffeeChatReviewContent.restore(
                        type = CoffeeChatReviewType.valueOf(requireNotNull(row.reviewType)),
                        keywords = keywordsByReviewId[reviewId].orEmpty(),
                        comment = row.commentText,
                    ),
                writtenAt = requireNotNull(row.createdAt).toInstant(),
            )
        }
    }

    /** MySQL 의 중복 키 오류(1062)인지. 외래키 위반(1452) 같은 다른 무결성 오류와 구분한다. */
    private fun IntegrityConstraintViolationException.isDuplicateKey(): Boolean =
        generateSequence(cause) { it.cause }
            .filterIsInstance<SQLException>()
            .any { it.errorCode == MYSQL_DUPLICATE_ENTRY }

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    private fun LocalDateTime.toInstant(): Instant = toInstant(ZoneOffset.UTC)

    private companion object {
        const val MYSQL_DUPLICATE_ENTRY = 1062
    }
}
