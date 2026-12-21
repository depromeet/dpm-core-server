package core.application.memberProfile.place.application.exception

import core.application.common.exception.BusinessException

class PlaceQueryMissingException : BusinessException(PlaceExceptionCode.MISSING_QUERY)
