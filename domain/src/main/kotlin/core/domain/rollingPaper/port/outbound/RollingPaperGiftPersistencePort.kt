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

    /** 링크(token)로 단건 조회. 확정·미리보기·받기에서 쓴다. */
    fun findByToken(token: String): RollingPaperGift?

    /** 보낸 탭(대기 중): [senderParticipantId] 의 SENT gift 를 [cohortId] 에서 작성 시각 내림차순(id 내림차순)으로. */
    fun findSentByParticipant(
        senderParticipantId: Long,
        cohortId: Long,
    ): List<RollingPaperGift>
}
