package core.domain.rollingPaper.port.outbound

import core.domain.rollingPaper.aggregate.RollingPaperGift

/**
 * 롤페와 함께 초대장(gift) 영속성 포트.
 *
 * - [save] 는 INSERT·UPDATE 모두 쓴다. 만들기에서 UNIQUE(sender_id, request_key)·UNIQUE(token) 가 겹치면
 *   `DataIntegrityViolationException` 이 그대로 올라오고(여기서 변환하지 않는다), 호출 측(서비스)이 멱등 재조회로 처리한다.
 * - [findSentByParticipant] 는 보낸 탭(대기 중)용: 해당 참여자의 SENT gift 를 현재 기수에서 작성 시각 내림차순으로.
 */
interface RollingPaperGiftPersistencePort {
    fun save(gift: RollingPaperGift): RollingPaperGift

    /** 멱등 재요청 판정용. 같은 (보낸 참여자, requestKey) gift 를 찾는다. */
    fun findBySenderIdAndRequestKey(
        senderParticipantId: Long,
        requestKey: String,
    ): RollingPaperGift?

    /** 링크(token)로 단건 조회. 미리보기에서 쓴다(잠금 불필요). */
    fun findByToken(token: String): RollingPaperGift?

    /**
     * 링크(token)로 단건을 비관적 쓰기 잠금으로 조회. 확정·받기처럼 읽은 뒤 행 전체를 저장하는 상태 전이에서 쓴다.
     * 잠금 없이 읽으면 확정(DRAFT→SENT)과 받기(→CLAIMED, rolling_paper_id)가 겹칠 때 서로의 변경을 덮어쓸 수 있다.
     * 호출 측 트랜잭션이 커밋될 때까지 행 잠금이 유지된다.
     */
    fun findByTokenForUpdate(token: String): RollingPaperGift?

    /**
     * gift id 로 단건을 비관적 쓰기 잠금으로 조회. 보낸 목록에서 지우기(숨기기)에서 쓴다.
     * 받기([findByTokenForUpdate])와 같은 행 잠금이라, 숨기기와 받기가 겹쳐도 서로의 상태를 덮어쓰지 않는다
     * (받기가 먼저면 숨기기가 CLAIMED 를 보고 막히고, 숨기기가 먼저면 받기는 hidden_at 과 무관하게 진행).
     */
    fun findByIdForUpdate(giftId: Long): RollingPaperGift?

    /**
     * 보낸 탭(대기 중): [senderParticipantId] 의 SENT gift 를 [cohortId] 에서 작성 시각 내림차순(id 내림차순)으로.
     * 보낸 목록에서 지운(hidden_at 이 있는) gift 는 제외한다.
     */
    fun findSentByParticipant(
        senderParticipantId: Long,
        cohortId: Long,
    ): List<RollingPaperGift>

    /**
     * 받은 목록 v2 의 fromGift 판정용. 주어진 롤페 id 들 중 gift 받기로 생긴(rolling_paper_id 가 연결된) id 집합만 돌려준다.
     * 롤페 장수와 무관하게 한 번에 조회한다(N+1 금지).
     */
    fun findClaimedRollingPaperIdsIn(rollingPaperIds: Set<Long>): Set<Long>
}
