package core.application.coffeeChat.request.application.service

import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.port.inbound.CoffeeChatRequestHistoryQueryUseCase
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 한 회원이 다른 회원에게 지금 커피챗을 신청할 수 있는지 판정한다.
 * 명함 화면의 신청 가능 여부 표시와 신청 생성(#858)의 최종 검증이 이 한 곳을 써서 기준이 갈리지 않게 한다.
 *
 * 판정 순서(앞에서 걸리면 뒤는 보지 않는다)
 * 0. 활성 기수가 없으면 판정하지 않고 COHORT-404-1 로 끝낸다. 번호가 가장 큰 이전 기수로 넘어가지 않는다.
 * 1. 신청자가 현재 기수 활동 회원이 아니면 판정하지 않고 MEMBER-404-04 로 끝낸다(커피챗 설정 API 의 호출자 자격과 같다).
 * 2. 본인에게 신청 → [CoffeeChatRequestBlockReason.SELF]
 * 3. 신청자가 명함을 등록하지 않음 → [CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED]
 * 4. 상대가 현재 기수 활동 회원이 아니거나 명함을 등록하지 않았거나 비공개로 둠 → [CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE]
 * 5. 상대가 이번 기수에 커피챗을 열어 두지 않음 → [CoffeeChatRequestBlockReason.TARGET_CLOSED]
 * 6. 신청 이력에 따른 제한(같은 상대 대기 중, 거절·만료 후 7일 이내와 재신청 가능 시각, 보낸 대기 3건).
 *    [CoffeeChatRequestHistoryQueryUseCase] 구현(CoffeeChatRequestHistoryQueryService)이 맡는다.
 *    그 빈을 올리지 않은 컨텍스트에서는 이 단계를 건너뛰어 1 ~ 5 를 통과하면 신청 가능으로 판정한다.
 *
 * 명함
 * - 신청자 본인의 명함을 3번에서 본다. 신청자 쪽 조건은 상대가 누구인지와 무관하므로 상대를 보기 전에 판정한다.
 *   명함이 없는 회원은 어느 디퍼의 화면에서도 같은 사유(명함 등록 필요)를 받고, 상대가 닫았는지·자격이 있는지는
 *   그 사유 뒤에 가려진다. 본인(2번)을 먼저 보는 것은 내 명함 미리보기가 언제나 SELF 로 나오게 하려는 것이다.
 * - 상대의 명함은 4번에서 상대 자격과 함께 본다. 명함이 없는 활동 회원은 디퍼 목록에 나오지 않고 명함 상세도
 *   BUSINESS_CARD-404-01 이므로, 회원 ID 로 직접 신청해도 "신청할 수 없는 상대"로 같은 취급을 한다.
 *   명함을 비공개로 둔 상대도 목록과 상세가 같으므로 여기서도 같다. 신청자 본인의 공개 여부는 보지 않는다.
 *   열어 둔 설정 행이 남아 있어도(명함 없이 열 수 없게 되기 전에 만들어진 행) 마찬가지다.
 * - 명함 존재는 명함 저장소([BusinessCardPersistencePort.findByMemberId])로 확인한다. 명함은 한 번 만들면
 *   회원 영구 삭제 말고는 지워지지 않고, 명함 저장·공개 여부 변경과 회원 영구 삭제는 모두 그 회원 행을 먼저 잠근다.
 *
 * 신청자가 자기 커피챗을 열어 두었는지는 보지 않는다. 본인이 닫아 두어도 다른 사람에게 신청할 수 있다.
 *
 * 화면 표시용 호출
 * 잠금 없이 읽어도 된다. 결과는 읽은 직후에 바뀔 수 있으므로 신청 생성 때 반드시 다시 판정한다.
 *
 * 신청 생성(#858)에서 다시 부를 때의 호출 계약
 * 판정과 신청 저장 사이에 상대가 닫거나 자격을 잃는 것, 같은 신청자의 동시 요청이 대기 한도를 함께 통과하는 것을 막으려면
 * 아래 순서를 지켜야 한다.
 * 1. 가장 바깥 트랜잭션을 READ_COMMITTED 로 시작한다.
 * 2. 신청자와 상대의 회원 행(members)을 member_id 오름차순으로 잠근다(MemberProfilePersistencePort.lockProfile, FOR UPDATE).
 *    두 회원을 항상 같은 순서로 잠가야 서로에게 동시에 신청하는 요청끼리 교착하지 않는다.
 *    잠금 결과가 null 이면 영구 삭제된 회원이다. 신청 행을 넣으면 외래키 위반이 되므로 판정 전에 끝낸다.
 * 3. 그 뒤에 같은 트랜잭션에서 [check] 를 부르고, 신청 가능일 때만 신청을 저장한다.
 * 이유
 * - 커피챗 설정 변경과 회원 영구 삭제는 해당 회원 행을 먼저 잠근다. 가입 승인, 역할 변경, 활동 상태 변경(MemberActivityService)도
 *   회원 행을 잠근다. 같은 행을 잠그면 그 변경과 신청 생성의 순서가 정해져, 상대가 닫은 뒤에 신청이 만들어지는 일이 없다.
 * - 같은 신청자의 동시 요청은 신청자 행 잠금으로 한 줄이 되어, 뒤 요청이 앞 요청이 저장한 대기 신청을 보고 한도를 판정한다.
 * - 기본 격리 수준(REPEATABLE READ)에서는 잠그기 전에 한 첫 조회 시점으로 스냅샷이 고정돼, 잠금을 기다리는 동안
 *   커밋된 닫힘·자격 상실·대기 신청을 보지 못한다. 그래서 READ_COMMITTED 여야 하고, 잠금보다 먼저 판정하면 안 된다.
 * - 이 컴포넌트는 격리 수준을 정하지 않고 호출자의 트랜잭션에 그대로 참여한다. 바깥 트랜잭션 없이 부르면
 *   읽기 전용 트랜잭션 하나로 실행된다.
 * 활성 기수는 판정 시점에 대체 없이 조회한다([CohortQueryUseCase.findActiveCohortId]). 호출자가 이미 구한 활성 기수가 있으면
 * 기수를 받는 [check] 로 넘겨, 판정·가능한 시간 조회·저장이 한 요청 안에서 같은 기수를 보게 한다.
 * 활동 상태 변경과 기수 전환은 기수 행(cohorts) → 회원 행 순서로 잠근다(MemberActivityService).
 * 신청 생성이 기수 행까지 잠가야 한다면 회원 행보다 먼저 잠가야 그 경로와 교착하지 않는다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatRequestEligibilityChecker(
    private val coffeeChatSettingQueryUseCase: CoffeeChatSettingQueryUseCase,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    /** 신청 이력 제한 판정. 구현 빈을 올리지 않은 컨텍스트에서는 null 로 주입된다. */
    private val requestHistoryQueryUseCase: CoffeeChatRequestHistoryQueryUseCase?,
) {
    /**
     * [requesterId] 가 [targetId] 에게 지금 신청할 수 있는지.
     * 활성 기수가 없으면 COHORT-404-1, 신청자가 현재 기수 활동 회원이 아니면 MEMBER-404-04.
     */
    fun check(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility =
        check(requesterId, targetId, cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException())

    /**
     * [check] 와 같은 판정을 호출자가 이미 구한 활성 기수 [cohortId] 로 한다. 활성 기수를 다시 읽지 않는다.
     * 신청자가 그 기수의 활동 회원이 아니면 MEMBER-404-04.
     */
    fun check(
        requesterId: MemberId,
        targetId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatRequestEligibility {
        memberProfileCardPersistencePort.findCurrentCohortProfile(requesterId, cohortId)
            ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        if (requesterId == targetId) return blocked(CoffeeChatRequestBlockReason.SELF)
        if (businessCardPersistencePort.findByMemberId(requesterId) == null) {
            return blocked(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
        }
        memberProfileCardPersistencePort.findCurrentCohortProfile(targetId, cohortId)
            ?: return blocked(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        if (businessCardPersistencePort.findByMemberId(targetId)?.isVisibleTo(requesterId) != true) {
            return blocked(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        }
        if (!coffeeChatSettingQueryUseCase.isOpen(targetId, cohortId)) {
            return blocked(CoffeeChatRequestBlockReason.TARGET_CLOSED)
        }
        return requestHistoryQueryUseCase?.judgeByHistory(requesterId, targetId)
            ?: CoffeeChatRequestEligibility.requestable()
    }

    private fun blocked(reason: CoffeeChatRequestBlockReason): CoffeeChatRequestEligibility =
        CoffeeChatRequestEligibility.blocked(reason)
}
