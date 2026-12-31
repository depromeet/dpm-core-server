package core.application.coffeeChat.request.application.exception

import core.application.common.exception.BusinessException

class CoffeeChatRequestException(
    code: CoffeeChatRequestExceptionCode,
) : BusinessException(code)
