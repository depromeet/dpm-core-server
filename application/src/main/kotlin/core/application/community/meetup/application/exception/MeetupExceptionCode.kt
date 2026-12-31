package core.application.community.meetup.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

/**
 * 모임 도메인 예외 코드.
 * 접두사는 단어 하나 — `MEETUP-` (COMMUNITY-·COMMUNITY_MEETUP- 금지).
 * 형식: `MEETUP-<HTTP>-<순번>`.
 */
enum class MeetupExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    TITLE_OR_DESCRIPTION_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-01", "모임명·소개가 올바르지 않습니다"),
    MEET_AT_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-02", "모임 일시가 올바르지 않습니다(과거 불가)"),
    PLACE_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-03", "장소 정보가 올바르지 않습니다"),
    CAPACITY_SHRINK_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-04", "현재 참여 인원보다 적게 줄일 수 없습니다"),
    OPEN_CHAT_LINK_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-05", "오픈채팅 링크 형식이 올바르지 않습니다"),
    REPRESENTATIVE_IMAGE_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-06", "대표 이미지가 올바르지 않습니다(본인 업로드 완료 필요)"),
    CATEGORY_INVALID(HttpStatus.BAD_REQUEST, "MEETUP-400-07", "모임 카테고리가 올바르지 않습니다"),
    PERMISSION_DENIED(HttpStatus.FORBIDDEN, "MEETUP-403-01", "모임을 조회할 권한이 없습니다"),
    CREATE_PERMISSION_DENIED(HttpStatus.FORBIDDEN, "MEETUP-403-02", "모임을 개설할 권한이 없습니다"),
    HOST_ONLY(HttpStatus.FORBIDDEN, "MEETUP-403-03", "모임 개설자만 사용할 수 있습니다"),
    MEETUP_NOT_FOUND(HttpStatus.NOT_FOUND, "MEETUP-404-02", "모임을 찾을 수 없습니다"),
    PARTICIPANT_NOT_FOUND(HttpStatus.NOT_FOUND, "MEETUP-404-03", "참여 이력이 없습니다"),
    ALREADY_JOINED(HttpStatus.CONFLICT, "MEETUP-409-01", "이미 참여 중인 모임입니다"),
    CAPACITY_FULL(HttpStatus.CONFLICT, "MEETUP-409-02", "정원이 마감됐습니다"),
    NOT_JOINABLE_STATUS(HttpStatus.CONFLICT, "MEETUP-409-03", "모집이 종료된 모임입니다"),
    HOST_CANNOT_SELF_CANCEL(
        HttpStatus.CONFLICT,
        "MEETUP-409-04",
        "개설자는 전체 취소(모임 삭제) API 를 사용해 주세요",
    ),
    MEETUP_NOT_EDITABLE(HttpStatus.CONFLICT, "MEETUP-409-05", "종료되거나 취소된 모임은 수정할 수 없습니다"),
    MEETUP_ALREADY_TERMINATED(HttpStatus.CONFLICT, "MEETUP-409-06", "이미 종료되거나 취소된 모임입니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
