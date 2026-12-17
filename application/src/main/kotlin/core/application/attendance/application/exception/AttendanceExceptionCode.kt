package core.application.attendance.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class AttendanceExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_ATTENDANCE_ID(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-01", "유효하지 않은 출석 아이디입니다"),
    ABSENCE_REASON_REQUIRED(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-02", "결석 사유를 입력해주세요"),
    ABSENCE_REASON_TOO_LONG(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-03", "결석 사유는 50자 이하로 입력해주세요"),
    INVALID_ABSENCE_REASON_IMAGE(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-04", "첨부할 수 없는 이미지입니다"),
    DUPLICATE_ABSENCE_REASON_IMAGE(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-05", "같은 이미지를 중복해서 첨부할 수 없습니다"),
    ATTENDANCE_NOT_FOUND(HttpStatus.NOT_FOUND, "ATTENDANCE-404-01", "출석을 찾을 수 없습니다"),
    ABSENCE_REASON_IMAGE_ALREADY_ATTACHED(HttpStatus.CONFLICT, "ATTENDANCE-409-02", "이미 다른 결석 사유서에 첨부된 이미지입니다"),
    ABSENCE_REASON_REVIEW_CONFLICT(HttpStatus.CONFLICT, "ATTENDANCE-409-03", "검토가 완료된 결석 사유서입니다"),
    INVALID_ABSENCE_REASON_CORRECTION(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-06", "심사 정정에 필요한 출석 상태를 확인해주세요"),
    ABSENCE_REASON_EVIDENCE_REQUIRED(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-07", "증빙 이미지를 한 장 이상 첨부해주세요"),
    DUPLICATE_ABSENCE_REASON_IMAGE_CONTENT(
        HttpStatus.BAD_REQUEST,
        "ATTENDANCE-400-08",
        "같은 내용의 이미지를 중복해서 첨부할 수 없습니다",
    ),
    UNSUPPORTED_ABSENCE_REASON_TYPE(HttpStatus.BAD_REQUEST, "ATTENDANCE-400-09", "정해진 결석 사유 중에서 골라주세요"),
    ABSENCE_REASON_TYPE_REQUIRED(
        HttpStatus.BAD_REQUEST,
        "ATTENDANCE-400-10",
        "유형을 알 수 없는 사유서예요. 유형을 골라 승인하거나 반려해주세요",
    ),
    ABSENCE_REASON_TYPE_MISMATCH(
        HttpStatus.BAD_REQUEST,
        "ATTENDANCE-400-11",
        "사유서에 정해진 유형과 다른 유형으로는 승인할 수 없어요",
    ),
    APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-04",
        "이미 승인된 사유서가 있어요. 사유서 심사에서 출석을 정정해 주세요.",
    ),
    ABSENCE_REASON_REVIEW_VERSION_CONFLICT(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-05",
        "결석 사유서의 심사 상태가 변경되었습니다. 다시 조회해주세요",
    ),
    ATTENDANCE_REOPEN_CLOSED(HttpStatus.CONFLICT, "ATTENDANCE-409-06", "이 세션의 출석 코드 인증을 다시 열 수 없습니다"),
    ABSENCE_REASON_EXPECTED_RESULT_CHANGED(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-07",
        "다른 주차 심사로 예상 출석 결과가 바뀌었어요. 사유서를 다시 조회해 결과를 확인해주세요",
    ),
    LATE_AND_EARLY_LEAVE_REQUIRED(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-08",
        "지각과 조퇴가 함께 있으면 지각+조퇴로 처리해 주세요. 잘못 입력한 기록이면 정정으로 바꿔 주세요.",
    ),
    LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-09",
        "이미 출석이나 지각으로 기록된 세션은 지각 인정 사유로 승인할 수 없어요. 반려하거나, 출석 기록이 잘못됐다면 먼저 정정해주세요",
    ),
    ATTENDANCE_STATUS_UNSUPPORTED(
        HttpStatus.CONFLICT,
        "ATTENDANCE-409-10",
        "지금 쓰지 않는 출석 상태가 남아 있어 승인할 수 없어요. 출석 기록을 먼저 정정해주세요",
    ),
    ABSENCE_REASON_NOT_FOUND(HttpStatus.NOT_FOUND, "ATTENDANCE-404-02", "결석 사유서를 찾을 수 없습니다"),
    ORGANIZER_CANNOT_RECORD_ATTENDANCE(
        HttpStatus.FORBIDDEN,
        "ATTENDANCE-403-01",
        "운영진은 출석 인증을 할 수 없습니다",
    ),
    ;

    override fun getStatus(): HttpStatus = this.status

    override fun getCode(): String = this.code

    override fun getMessage(): String = this.message
}
