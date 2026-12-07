package core.domain.auth.vo

/**
 * JWT 소유자 타입. 회원 또는 롤링페이퍼 외부인.
 *
 * 토큰에 `subject_type` claim 으로 저장된다. 회원 id 와 외부인 id 가 각각 자신의 시퀀스로
 * 발급되어 값이 겹칠 수 있기 때문에, claim 없이 subject(Long) 만으로는 두 주체를 구분할 수 없다.
 *
 * 하위 호환: claim 이 없는 토큰(배포 전 발급분)은 [MEMBER] 로 간주한다.
 * 롤페 기능이 종료돼도 이 타입은 유지한다(해로울 게 없고 호환성을 보장).
 */
enum class SubjectType {
    MEMBER,
    EXTERNAL_MEMBER,
    ;

    companion object {
        const val CLAIM_NAME = "subject_type"

        /** null·unknown 값은 [MEMBER] 로 간주한다. 하위 호환용. */
        fun fromOrDefault(value: String?): SubjectType =
            value?.let { raw -> runCatching { valueOf(raw) }.getOrNull() } ?: MEMBER
    }
}
