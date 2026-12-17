package core.application.memberProfile.application.exception

import core.application.common.exception.BusinessException

class InvalidSocialBadgeUrlException : BusinessException(SocialBadgeExceptionCode.INVALID_URL)
