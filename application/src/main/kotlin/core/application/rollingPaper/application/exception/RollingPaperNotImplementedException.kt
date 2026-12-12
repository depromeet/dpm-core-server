package core.application.rollingPaper.application.exception

import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode

/**
 * 명세만 제공하는 스텁 API가 던진다(#625 방식). 각 기능 구현 PR에서 해당 API의 던짐·501 응답을 제거한다.
 */
class RollingPaperNotImplementedException(
    code: ExceptionCode = RollingPaperExceptionCode.NOT_IMPLEMENTED,
) : BusinessException(code)
