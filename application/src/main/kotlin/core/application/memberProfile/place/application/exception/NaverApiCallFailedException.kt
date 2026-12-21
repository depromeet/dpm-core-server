package core.application.memberProfile.place.application.exception

import core.application.common.exception.BusinessException

class NaverApiCallFailedException : BusinessException(PlaceExceptionCode.NAVER_API_CALL_FAILED)
