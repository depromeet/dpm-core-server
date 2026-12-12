package core.application.member.application.service

import core.application.member.application.exception.MemberIdRequiredException
import core.application.member.application.service.oauth.MemberOAuthService
import core.application.member.application.service.role.MemberRoleService
import core.application.member.application.service.team.MemberTeamService
import core.application.refreshToken.application.service.RefreshTokenIssueService
import core.domain.authorization.vo.RoleType
import core.domain.member.aggregate.Member
import core.domain.member.enums.LoginMethod
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.HandleMemberLoginUseCase
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.vo.LoginIdentity
import core.domain.member.vo.MemberId
import core.domain.security.oauth.dto.LoginResult
import core.domain.security.oauth.dto.OAuthAttributes
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class MemberLoginService(
    private val memberPersistencePort: MemberPersistencePort,
    private val identityLock: MemberIdentityLockService,
    private val memberOAuthService: MemberOAuthService,
    private val refreshTokenIssueService: RefreshTokenIssueService,
    private val memberRoleService: MemberRoleService,
    private val memberTeamService: MemberTeamService,
) : HandleMemberLoginUseCase {
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @TrackMemberBadges
    override fun handleLoginSuccess(
        authAttributes: OAuthAttributes,
        deviceId: String?,
    ): LoginResult {
        val provider = authAttributes.getProvider()
        val externalId = authAttributes.getExternalId()
        val loginMethod = LoginMethod.from(provider)

        // 1. OAuth 연동 계정 존재 여부 확인
        val memberOAuth =
            memberOAuthService.findByProviderAndExternalId(provider, externalId)

        if (memberOAuth != null) {
            identityLock.lockOAuth(memberOAuth)
            val member =
                memberPersistencePort.findById(memberOAuth.memberId)
                    ?: recoverOrCreateMemberForOrphanedOAuth(authAttributes).also {
                        identityLock.lockMember(requireNotNull(it.id))
                        memberOAuthService.relinkMemberOAuthProvider(it, authAttributes)
                    }
            if (member.deletedAt != null || member.status == MemberStatus.WITHDRAWN) return LoginResult(null)
            memberOAuthService.syncEmail(authAttributes)
            return handleExistingMemberLogin(member, deviceId, LoginIdentity(loginMethod, memberOAuth.id!!.value))
        }

        // 2. OAuth 연동 없음 → 신규 회원 플로우
        return handleUnregisteredMember(authAttributes, deviceId, loginMethod)
    }

    private fun generateLoginResult(
        memberId: MemberId,
        deviceId: String?,
        loginIdentity: LoginIdentity,
    ): LoginResult = LoginResult(refreshTokenIssueService.issueForLogin(memberId, deviceId, loginIdentity))

    private fun handleExistingMemberLogin(
        member: Member,
        deviceId: String?,
        loginIdentity: LoginIdentity,
    ): LoginResult {
        val memberId = member.id ?: return LoginResult(null)

        if (member.deletedAt == null) {
            memberTeamService.ensureMemberTeamInitialized(memberId)
        }

        if (memberPersistencePort.existsDeletedMemberById(memberId.value) || member.status == MemberStatus.WITHDRAWN) {
            return LoginResult(null)
        }

        memberRoleService.ensureGuestRoleAssigned(memberId)

        if (member.status == MemberStatus.PENDING) {
            return generateLoginResult(memberId, deviceId, loginIdentity)
        }

        return generateLoginResult(memberId, deviceId, loginIdentity)
    }

    private fun handleUnregisteredMember(
        authAttributes: OAuthAttributes,
        deviceId: String?,
        loginMethod: LoginMethod,
    ): LoginResult {
        val member = createNewMember(authAttributes.getEmail(), authAttributes.getName())

        identityLock.lockMember(requireNotNull(member.id))
        if (member.deletedAt != null || member.status == MemberStatus.WITHDRAWN) return LoginResult(null)
        val savedOAuth = memberOAuthService.addMemberOAuthProvider(member, authAttributes)
        memberRoleService.ensureGuestRoleAssigned(member.id ?: throw MemberIdRequiredException())

        return handleExistingMemberLogin(member, deviceId, LoginIdentity(loginMethod, savedOAuth.id!!.value))
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @TrackMemberBadges
    override fun loginExistingMemberOnly(
        authAttributes: OAuthAttributes,
        deviceId: String?,
    ): LoginResult? {
        val provider = authAttributes.getProvider()
        val externalId = authAttributes.getExternalId()
        val loginMethod = LoginMethod.from(provider)

        val memberOAuth =
            memberOAuthService.findByProviderAndExternalId(provider, externalId)
                ?: return null // OAuth 연동 없음 → 외부인 경로로 폴백

        identityLock.lockOAuth(memberOAuth)
        val member =
            memberPersistencePort.findById(memberOAuth.memberId)
                ?: return null // 고아 OAuth → 외부인으로 처리

        if (member.deletedAt != null || member.status == MemberStatus.WITHDRAWN) return LoginResult(null)
        // 재신청한 기존 회원은 현재 기수 권한이 없어도 과거 기수의 활동 역할로 식별한다.
        if (!member.isAllowed() &&
            memberRoleService.getRoleNamesByMemberId(memberOAuth.memberId).none { it in ACTIVITY_ROLES }
        ) {
            return null
        }

        memberOAuthService.syncEmail(authAttributes)
        return handleExistingMemberLogin(member, deviceId, LoginIdentity(loginMethod, memberOAuth.id!!.value))
    }

    private fun recoverOrCreateMemberForOrphanedOAuth(authAttributes: OAuthAttributes): Member =
        createNewMember(authAttributes.getEmail(), authAttributes.getName())

    private fun createNewMember(
        email: String,
        name: String,
    ): Member = memberPersistencePort.save(Member.createPending(email, name))

    private companion object {
        val ACTIVITY_ROLES = setOf(RoleType.Deeper.code, RoleType.Organizer.code, RoleType.Core.code)
    }
}
