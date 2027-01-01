package core.domain.coffeeChat.review.enums

/**
 * 만난 뒤 상대에게 남기는 긍정 키워드. DB 에는 이름 그대로 저장한다.
 * 화면 문구는 클라이언트가 그린다. 서버는 코드값만 주고받는다. 선언 순서가 응답의 키워드 순서다.
 */
enum class CoffeeChatReviewKeyword {
    /** 새로운 관점을 얻었다. */
    NEW_PERSPECTIVE,

    /** 상대가 준비를 잘해 왔다. */
    WELL_PREPARED,

    /** 대화가 편안했다. */
    COMFORTABLE,

    /** 설명을 잘해 줬다. */
    CLEAR_EXPLANATION,

    /** 현업 이야기가 유익했다. */
    INDUSTRY_INSIGHT,
}
