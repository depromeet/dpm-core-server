package core.application.coffeeChat.talkMenu.application.exception

import core.application.common.exception.BusinessException

class CoffeeChatTalkMenuException(
    code: CoffeeChatTalkMenuExceptionCode,
) : BusinessException(code)
