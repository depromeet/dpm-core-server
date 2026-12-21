package core.application.memberProfile.place.application.exception

import core.application.common.exception.BusinessException

class PlaceQuotaExceededException : BusinessException(PlaceExceptionCode.QUOTA_EXCEEDED)
