package core.application.coffeeChat.setting.application.exception

import core.application.common.exception.BusinessException

class CoffeeChatSettingException(
    code: CoffeeChatSettingExceptionCode,
) : BusinessException(code)
