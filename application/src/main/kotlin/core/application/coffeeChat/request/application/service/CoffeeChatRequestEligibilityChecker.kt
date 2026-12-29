package core.application.coffeeChat.request.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.port.inbound.CoffeeChatRequestHistoryQueryUseCase
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 한 회원이 다른 회원에게 지금 커피챗을 신청할 수 있는지 판정한다.
 * 명함 화면의 신청 가능 여부 표시와 신청 생성(#858)의 최종 검증이 이 한 곳을 써서 기준이 갈리지 않게 한다.
 *
 * 판정 순서(앞에서 걸리면 뒤는 보지 않는다)
 * 1. 신청자가 현재 기수 활동 회원이 아니면 판정하지 않고 MEMBER-404-04 로 끝낸다(커피챗 설정 API 의 호출자 자격과 같다).
 * 2. 본인에게 신청 → [CoffeeChatRequestBlockReason.SELF]
 * 3. 상대가 현재 기수 활동 회원이 아님 → [CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE]
 * 4. 상대가 이번 기수에 커피챗을 열어 두지 않음 → [CoffeeChatRequestBlockReason.TARGET_CLOSED]
 * 5. 신청 이력에 따른 제한(같은 상대 대기 중, 거절·만료 후 7일 이내와 재신청 가능 시각, 보낸 대기 3건).
 *    [CoffeeChatRequestHistoryQueryUseCase] 구현(CoffeeChatRequestHistoryQueryService)이 맡는다.
 *    그 빈을 올리지 않은 컨텍스트에서는 이 단계를 건너뛰어 1 ~ 4 를 통과하면 신청 가능으로 판정한다.
 *
 * 신청자가 자기 커피챗을 열어 두었는지는 보지 않는다. 본인이 닫아 두어도 다른 사람에게 신청할 수 있다.
 * 상대가 명함을 등록했는지도 여기서는 보지 않는다. 명함 화면은 미등록 상대를 404 로 먼저 돌려보내므로 영향이 없고,
 * 신청 생성(#858)도 미등록 상대를 따로 막지 않는다. 막을지는 기획에서 정해지면 이 판정에 사유를 더한다.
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
 * 활성 기수는 판정 시점에 조회한다. 활동 상태 변경과 기수 전환은 기수 행(cohorts) → 회원 행 순서로 잠근다(MemberActivityService).
 * 신청 생성이 기수 행까지 잠가야 한다면 회원 행보다 먼저 잠가야 그 경로와 교착하지 않는다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatRequestEligibilityChecker(
    private val coffeeChatSettingQueryUseCase: CoffeeChatSettingQueryUseCase,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    /** 신청 이력 제한 판정. 구현 빈을 올리지 않은 컨텍스트에서는 null 로 주입된다. */
    private val requestHistoryQueryUseCase: CoffeeChatRequestHistoryQueryUseCase?,
) {
    /**
     * [requesterId] 가 [targetId] 에게 지금 신청할 수 있는지.
     * 신청자가 현재 기수 활동 회원이 아니면 MEMBER-404-04.
     */
    fun check(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        memberProfileCardPersistencePort.findCurrentCohortProfile(requesterId, cohortId)
            ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        if (requesterId == targetId) return blocked(CoffeeChatRequestBlockReason.SELF)
        memberProfileCardPersistencePort.findCurrentCohortProfile(targetId, cohortId)
            ?: return blocked(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        if (!coffeeChatSettingQueryUseCase.isOpen(targetId)) return blocked(CoffeeChatRequestBlockReason.TARGET_CLOSED)
        return requestHistoryQueryUseCase?.judgeByHistory(requesterId, targetId)
            ?: CoffeeChatRequestEligibility.requestable()
    }

    private fun blocked(reason: CoffeeChatRequestBlockReason): CoffeeChatRequestEligibility =
        CoffeeChatRequestEligibility.blocked(reason)
}
