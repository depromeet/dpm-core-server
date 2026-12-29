package core.application.coffeeChat.review.application.exception

import core.application.common.exception.BusinessException

class CoffeeChatReviewException(
    code: CoffeeChatReviewExceptionCode,
) : BusinessException(code)
