package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.domain.rollingPaper.aggregate.RollingPaper

/**
 * 롤링페이퍼 내용 검증. 작성(v1 [RollingPaperCommandService])과 초대장([RollingPaperGiftService])이
 * 같은 규칙을 쓰도록 한곳에 둔다.
 * - 공백만(제로폭 문자 제외)은 400-01. VARCHAR(200) 은 코드포인트 기준이라 UTF-16 길이가 아니라 코드포인트로 센다(이모지 대응) → 초과면 400-02.
 */
object RollingPaperContentPolicy {
    fun validate(content: String) {
        if (content.isBlank()) throw BusinessException(RollingPaperExceptionCode.CONTENT_REQUIRED)
        if (content.codePointCount(0, content.length) > RollingPaper.MAX_CONTENT_LENGTH) {
            throw BusinessException(RollingPaperExceptionCode.CONTENT_TOO_LONG)
        }
    }
}
