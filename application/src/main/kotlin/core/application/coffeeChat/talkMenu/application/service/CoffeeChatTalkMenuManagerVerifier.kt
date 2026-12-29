package core.application.coffeeChat.talkMenu.application.service

import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.domain.authorization.port.outbound.RolePersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.MemberActivityPersistencePort
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Component

/**
 * 토크 메뉴 세트를 관리하려는 회원이 대상 기수에서 관리 권한을 갖는지 다시 확인한다.
 *
 * 컨트롤러의 권한 검사는 요청이 들어온 시점의 활성 기수로 계산한 권한을 본다. 그 직후 활성 기수가 바뀌면
 * 서비스는 새 활성 기수의 세트를 다루게 되므로, 서비스가 읽은 기수를 기준으로 같은 규칙을 한 번 더 적용한다.
 * 역할이 그 기수에서 유효한지는 요청 권한을 계산할 때와 같은 [CurrentCohortRoleResolver] 로 판단한다.
 */
@Component
class CoffeeChatTalkMenuManagerVerifier(
    private val currentCohortRoleResolver: CurrentCohortRoleResolver,
    private val memberRolePersistencePort: MemberRolePersistencePort,
    private val memberCohortPersistencePort: MemberCohortPersistencePort,
    private val memberActivityPersistencePort: MemberActivityPersistencePort,
    private val rolePersistencePort: RolePersistencePort,
) {
    /** [cohortId] 기수에서 관리 권한이 없으면 컨트롤러의 권한 검사와 같은 403(GLOBAL-403-01)으로 거절한다. */
    fun requireManager(
        memberId: MemberId,
        cohortId: CohortId,
    ) {
        val effectiveRoleNames =
            currentCohortRoleResolver.filterEffectiveRoles(
                assignments = memberRolePersistencePort.findActiveRoleAssignmentsByMemberId(memberId.value),
                context =
                    CurrentCohortRoleResolver.CohortRoleContext(
                        activeCohortId = cohortId.value,
                        memberCohortIds = memberCohortPersistencePort.findCohortIdsByMemberId(memberId.value).toSet(),
                        activityStatus = memberActivityPersistencePort.find(memberId.value, cohortId.value)?.status,
                    ),
            )
        val permissions = rolePersistencePort.findAllPermissionsByMemberIdAndRoleNames(memberId, effectiveRoleNames)
        if (MANAGE_PERMISSION !in permissions) throw BusinessException(GlobalExceptionCode.ACCESS_DENIED)
    }

    companion object {
        /** 토크 메뉴 관리 API 의 @PreAuthorize 가 요구하는 권한과 같은 값이다. */
        const val MANAGE_PERMISSION = "update:member"
    }
}
