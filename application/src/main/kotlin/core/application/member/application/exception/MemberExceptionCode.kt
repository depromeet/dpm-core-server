package core.application.member.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class MemberExceptionCode(
    @JvmField
    val status: HttpStatus,
    @JvmField
    val code: String,
    @JvmField
    val message: String,
) : ExceptionCode {
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER-404-01", "멤버를 찾을 수 없습니다"),
    INVALID_MEMBER_ID(HttpStatus.BAD_REQUEST, "MEMBER-400-01", "유효하지 않은 멤버 ID입니다"),
    COHORT_MEMBERS_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER-404-02", "기수에 속한 멤버를 찾을 수 없습니다"),
    MEMBER_ID_REQUIRED(HttpStatus.BAD_REQUEST, "MEMBER-400-2", "멤버 ID는 null일 수 없습니다"),
    MEMBER_TEAM_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER-404-03", "멤버의 팀을 찾을 수 없습니다"),
    MEMBER_PROFILE_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER-404-04", "조회할 수 없는 디퍼입니다"),
    MEMBER_NAME_AUTHORITY_REQUIRED(HttpStatus.BAD_REQUEST, "MEMBER-400-3", "멤버 이름과 권한은 null일 수 없습니다"),
    MEMBER_STAUTS_ALREADY_UPDATED(HttpStatus.BAD_REQUEST, "MEMBER-400-4", "멤버 상태가 이미 업데이트 되었습니다"),
    INVALID_EMAIL_PASSWORD(HttpStatus.UNAUTHORIZED, "MEMBER-401-01", "이메일 또는 비밀번호가 올바르지 않습니다"),
    MEMBER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "MEMBER-403-01", "로그인이 제한된 회원입니다"),
    APPLE_LOGIN_MEMBER_REQUIRED(HttpStatus.FORBIDDEN, "MEMBER-403-02", "Apple 로그인 회원만 사용할 수 있습니다"),
    MEMBER_SELF_DELETION_NOT_ALLOWED(HttpStatus.FORBIDDEN, "MEMBER-403-03", "관리자는 본인 계정을 삭제할 수 없습니다"),
    MEMBER_PURGE_MASTER_ONLY(HttpStatus.FORBIDDEN, "MEMBER-403-04", "회원 영구 삭제는 MASTER만 할 수 있습니다"),
    MEMBER_HARD_DELETE_RETIRED(HttpStatus.GONE, "MEMBER-410-01", "영구 삭제 API는 더 이상 제공하지 않습니다. 멤버 관리 삭제 API를 사용해주세요"),
    INVALID_MEMBER_PART(HttpStatus.BAD_REQUEST, "MEMBER-400-05", "유효하지 않은 멤버 파트입니다"),
    MEMBER_DELETED(HttpStatus.UNAUTHORIZED, "MEMBER-401-02", "탈퇴한 회원입니다"),
    INVALID_MEMBER_MANAGEMENT_UPDATE(HttpStatus.BAD_REQUEST, "MEMBER-400-06", "멤버 수정 요청이 올바르지 않습니다"),
    MEMBER_MANAGEMENT_TARGET_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER-400-07", "현재 기수의 승인된 멤버만 수정할 수 있습니다"),
    INVALID_MEMBER_MANAGEMENT_TEAM(HttpStatus.BAD_REQUEST, "MEMBER-400-08", "현재 기수에 속한 팀을 선택해주세요"),
    INVALID_MEMBER_APPROVAL(HttpStatus.BAD_REQUEST, "MEMBER-400-09", "가입 승인 요청이 올바르지 않습니다"),
    MEMBER_APPROVAL_TARGET_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER-400-10", "현재 기수 또는 기수 없는 가입 대기자만 승인할 수 있습니다"),
    MEMBER_REJECTION_TARGET_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER-400-11", "현재 기수 또는 기수 없는 가입 대기자만 반려할 수 있습니다"),
    MEMBER_REAPPLICATION_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER-400-12", "반려된 회원만 가입을 재신청할 수 있습니다"),
    MEMBER_ADMISSION_CHANGE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER-400-13", "가입 반려와 재신청은 전용 API를 사용해주세요"),
    INVALID_MEMBER_MERGE(HttpStatus.BAD_REQUEST, "MEMBER-400-21", "가입 대기 소셜 계정은 현재 기수 승인 계정 또는 가입 대기 계정에만 통합할 수 있습니다"),
    MEMBER_SHARED_RECORDS_EXIST(HttpStatus.CONFLICT, "MEMBER-409-72", "작성하거나 주최한 공지·회식·정산·모임이 있어 삭제할 수 없습니다"),
    MEMBER_PAST_COHORT_DELETION_NOT_ALLOWED(
        HttpStatus.CONFLICT,
        "MEMBER-409-73",
        "활성 기수 회원이 아니면 운영진 삭제로 지울 수 없습니다",
    ),
    MEMBER_OAUTH_CONFLICT(HttpStatus.CONFLICT, "MEMBER-409-21", "로그인 수단이 충돌하거나 소유 계정이 변경되었습니다. 다시 로그인해주세요"),
    INVALID_MEMBER_BADGE_VERSION(HttpStatus.BAD_REQUEST, "MEMBER-400-31", "NEW 확인 버전이 올바르지 않습니다"),
    MEMBER_BADGE_COHORT_CHANGED(HttpStatus.CONFLICT, "MEMBER-409-31", "관리 기수가 변경되었습니다. 다시 조회해주세요"),
    INVALID_MEMBER_PROFILE_NAME(HttpStatus.BAD_REQUEST, "MEMBER-400-41", "이름은 255자 이내의 완성형 한글과 단어 사이 공백으로 입력해주세요"),
    MEMBER_PROFILE_COMPLETION_REQUIRED(HttpStatus.CONFLICT, "MEMBER-409-42", "이름과 파트 입력을 완료해주세요"),
    MEMBER_PROFILE_ALREADY_COMPLETED(HttpStatus.CONFLICT, "MEMBER-409-41", "이미 프로필 입력을 완료했습니다"),
    MEMBER_LAST_LOGIN_ACCOUNT(HttpStatus.CONFLICT, "MEMBER-409-51", "마지막 로그인 수단은 해제할 수 없습니다"),
    MEMBER_ACCOUNT_REAUTH_REQUIRED(HttpStatus.UNAUTHORIZED, "MEMBER-401-51", "다시 로그인한 후 계정 연결을 진행해주세요"),
    MEMBER_ACTIVITY_RESTORE_NOT_ALLOWED(HttpStatus.CONFLICT, "MEMBER-409-61", "활동 정지 또는 종료된 기수에서는 활동을 다시 시작할 수 없습니다"),
    MEMBER_ACTIVITY_NOT_INITIALIZED(HttpStatus.CONFLICT, "MEMBER-409-62", "기수별 활동 정보를 확인한 후 다시 요청해주세요"),
    MEMBER_ACCOUNT_LINK_INVALID(HttpStatus.BAD_REQUEST, "MEMBER-400-51", "계정 연결 요청이 만료되었거나 올바르지 않습니다. 다시 시작해주세요"),
    MEMBER_APPROVAL_WELCOME_NOT_ALLOWED(HttpStatus.CONFLICT, "MEMBER-409-71", "승인된 회원만 승인 완료 화면을 확인할 수 있습니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
