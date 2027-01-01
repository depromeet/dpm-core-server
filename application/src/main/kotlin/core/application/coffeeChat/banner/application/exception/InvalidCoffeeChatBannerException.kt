package core.application.coffeeChat.banner.application.exception

import core.application.common.exception.BusinessException

class InvalidCoffeeChatBannerException(
    code: CoffeeChatBannerExceptionCode,
) : BusinessException(code)
