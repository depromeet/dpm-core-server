package core.persistence.coffeeChat.review.repository

import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEWS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEW_KEYWORDS

/**
 * 신청을 지우기 전에 그 신청([requestIds])에 남은 후기와 키워드를 모두 지운다. 두 참여자의 후기를 함께 지운다.
 * 한쪽 회원이 사라진 신청은 통째로 지워지므로, 남은 상대가 쓴 후기도 가리킬 신청이 없어진다.
 *
 * 후기·키워드 테이블의 외래키는 ON DELETE CASCADE 가 아니라서, 이 정리를 하지 않으면 신청 행 삭제가 외래키에 막힌다.
 * 회원 영구 삭제가 그 회원의 회원 행을 잠근 뒤에 부른다(신청 정리와 같은 트랜잭션). 후기 작성도 두 당사자의 회원 행을
 * 잠근 뒤에 후기를 넣으므로, 이 조회와 삭제 사이에 그 신청의 새 후기가 끼어들지 않는다.
 * 후기는 (신청, 작성자) 유니크 인덱스로 찾고 PK 로 지워 다른 신청의 후기 행에는 잠금이 걸리지 않게 한다.
 */
internal fun DSLContext.deleteCoffeeChatReviewsOfRequests(requestIds: Collection<Long>) {
    if (requestIds.isEmpty()) return
    val reviewIds =
        select(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID)
            .from(COFFEE_CHAT_REVIEWS)
            .where(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REQUEST_ID.`in`(requestIds))
            .fetch(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID)
            .filterNotNull()
            .sorted()
    if (reviewIds.isEmpty()) return
    // 자식(키워드)부터 지운다.
    deleteFrom(COFFEE_CHAT_REVIEW_KEYWORDS)
        .where(COFFEE_CHAT_REVIEW_KEYWORDS.COFFEE_CHAT_REVIEW_ID.`in`(reviewIds))
        .execute()
    deleteFrom(COFFEE_CHAT_REVIEWS)
        .where(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID.`in`(reviewIds))
        .execute()
}
