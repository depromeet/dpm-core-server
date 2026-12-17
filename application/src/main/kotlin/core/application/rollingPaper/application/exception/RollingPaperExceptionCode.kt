package core.application.rollingPaper.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class RollingPaperExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    CONTENT_REQUIRED(HttpStatus.BAD_REQUEST, "ROLLING_PAPER-400-01", "내용을 입력해주세요"),
    CONTENT_TOO_LONG(HttpStatus.BAD_REQUEST, "ROLLING_PAPER-400-02", "내용은 200자 이내여야 합니다"),
    EVENT_NOT_OPEN(HttpStatus.BAD_REQUEST, "ROLLING_PAPER-400-03", "롤링페이퍼 작성 기간이 아닙니다"),
    CANNOT_REPLY(HttpStatus.BAD_REQUEST, "ROLLING_PAPER-400-05", "답장할 수 없는 롤링페이퍼입니다"),
    REPORT_REASON_INVALID(
        HttpStatus.BAD_REQUEST,
        "ROLLING_PAPER-400-06",
        "신고 사유 형식이 올바르지 않습니다(직접 입력은 공백 불가, 100자 이내)",
    ),
    RECIPIENT_NAME_INVALID(
        HttpStatus.BAD_REQUEST,
        "ROLLING_PAPER-400-07",
        "받는 사람 이름을 확인해주세요(1~10자, 줄바꿈·공백만은 불가)",
    ),
    SELF_WRITE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "ROLLING_PAPER-403-01", "본인에게는 작성할 수 없습니다"),
    REPORT_OWN_NOT_ALLOWED(HttpStatus.FORBIDDEN, "ROLLING_PAPER-403-02", "본인이 쓴 글은 신고할 수 없습니다"),
    NOT_CURRENT_COHORT_DEEPER(
        HttpStatus.FORBIDDEN,
        "ROLLING_PAPER-403-03",
        "현재 기수 디퍼만 받는 사람 목록에서 작성할 수 있습니다",
    ),
    GIFT_CLAIM_SELF_NOT_ALLOWED(
        HttpStatus.FORBIDDEN,
        "ROLLING_PAPER-403-04",
        "본인이 보낸 롤링페이퍼 링크는 받을 수 없습니다",
    ),
    RECEIVER_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-01", "받는 사람을 찾을 수 없습니다"),
    ROLLING_PAPER_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-02", "롤링페이퍼를 찾을 수 없습니다"),
    INVITE_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-03", "유효하지 않은 초대링크입니다"),
    PAGE_OWNER_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-04", "해당 디퍼를 찾을 수 없습니다"),
    EXTERNAL_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-05", "외부인 계정을 찾을 수 없습니다"),
    GIFT_NOT_FOUND(HttpStatus.NOT_FOUND, "ROLLING_PAPER-404-06", "유효하지 않은 롤링페이퍼 링크입니다"),
    DUPLICATE_REQUEST(
        HttpStatus.CONFLICT,
        "ROLLING_PAPER-409-01",
        "같은 requestKey 재요청. 이미 전송된 것이므로 FE는 성공으로 처리",
    ),
    PARTICIPANT_CONFLICT(
        HttpStatus.CONFLICT,
        "ROLLING_PAPER-409-02",
        "참여자 생성이 동시에 겹쳤습니다. 같은 requestKey 로 잠시 후 다시 시도해주세요",
    ),
    ALREADY_REPORTED(
        HttpStatus.CONFLICT,
        "ROLLING_PAPER-409-03",
        "이미 신고한 롤링페이퍼입니다",
    ),
    GIFT_ALREADY_CLAIMED(
        HttpStatus.CONFLICT,
        "ROLLING_PAPER-409-04",
        "이미 다른 사람이 받은 롤링페이퍼입니다",
    ),
    NOT_IMPLEMENTED(
        HttpStatus.NOT_IMPLEMENTED,
        "ROLLING_PAPER-501-01",
        "명세만 제공하는 API입니다. 기능 구현 후 사용할 수 있습니다",
    ),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
