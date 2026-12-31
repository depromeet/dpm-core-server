package core.domain.authorization.enums

enum class Action {
    CREATE,
    READ,
    UPDATE,
    DELETE,

    /**
     * 모임 참여(join) 액션.
     * 기존 CRUD 와 성격이 다른 참여형 액션으로, DB seed 및 `@PreAuthorize("hasAuthority('participant_create:meetup')")`
     * 와의 호환성을 위해 유지한다.
     */
    PARTICIPANT_CREATE,
}
