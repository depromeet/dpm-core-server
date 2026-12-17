package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.RollingPaperGiftPreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperGiftResponse
import core.domain.rollingPaper.enums.RollingPaperGiftState
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.service.RollingPaperRecipientName
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * "롤페와 함께 초대장 보내기"(#832) **Mock** 서비스. FE 선연동용으로, 요청 검증(인증·기간·내용·이름·토큰 형식)은
 * 실제와 같게 하고 DB 저장 없이 고정 응답만 돌려준다. 실제 저장·상태 전이(DRAFT/SENT/CLAIMED)는 후속 PR 에서 붙인다.
 *
 * - 인증(401)은 컨트롤러의 `@CurrentRollingPaperPrincipal` 리졸버가, 미리보기의 비로그인 허용은
 *   `@CurrentRollingPaperPrincipalOrNull` 가 처리하므로 여기서는 principal 을 받지 않는다.
 * - token 은 형식만 검사한다(소문자+숫자 16자, 아니면 404-06). 값에 따라 응답을 바꾸는 분기는 두지 않는다(Mock 이라 전부 같은 고정 응답).
 */
@Service
class RollingPaperGiftService(
    private val eventProperties: RollingPaperEventProperties,
    private val clock: Clock,
) {
    /** 만들기: 기간 → 내용 → 받는 사람 이름 순으로 검증하고 고정 token·giftId 를 돌려준다. */
    fun create(
        recipientName: String,
        content: String,
    ): RollingPaperGiftResponse {
        requireOpen()
        RollingPaperContentPolicy.validate(content)
        validateRecipientName(recipientName)
        return RollingPaperGiftResponse(giftId = MOCK_GIFT_ID, token = MOCK_TOKEN)
    }

    /** 확정(공유 완료 확인): 토큰 형식만 검사한다. Mock 은 저장이 없어 아무것도 하지 않는다(204). */
    fun confirm(token: String) {
        requireValidToken(token)
    }

    /** 미리보기(비로그인 허용): 토큰 형식만 검사하고 고정 응답. 내용은 주지 않는다. */
    fun preview(token: String): RollingPaperGiftPreviewResponse {
        requireValidToken(token)
        return RollingPaperGiftPreviewResponse(senderName = MOCK_SENDER_NAME, state = RollingPaperGiftState.CLAIMABLE)
    }

    /** 받기: 토큰 형식·기간(400-03, 실제)을 검사하고 고정 rollingPaperId 를 돌려준다. 실제 구현에서는 진짜 롤페를 생성한다. */
    fun claim(token: String): Long {
        requireValidToken(token)
        requireOpen()
        return MOCK_ROLLING_PAPER_ID
    }

    private fun validateRecipientName(recipientName: String) {
        try {
            RollingPaperRecipientName.normalize(recipientName)
        } catch (_: IllegalArgumentException) {
            throw BusinessException(RollingPaperExceptionCode.RECIPIENT_NAME_INVALID)
        }
    }

    private fun requireOpen() {
        if (!eventProperties.period.isOpenAt(clock.instant())) {
            throw BusinessException(RollingPaperExceptionCode.EVENT_NOT_OPEN)
        }
    }

    private fun requireValidToken(token: String) {
        if (!TOKEN_FORMAT.matches(token)) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
    }

    private companion object {
        private const val MOCK_GIFT_ID = 1L
        private const val MOCK_TOKEN = "mockgift00000001"
        private const val MOCK_SENDER_NAME = "홍길동"
        private const val MOCK_ROLLING_PAPER_ID = 0L
        private val TOKEN_FORMAT = Regex("^[a-z0-9]{${InviteSlugGenerator.LENGTH}}$")
    }
}
