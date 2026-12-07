package core.application.rollingPaper.application.service

import core.application.refreshToken.application.support.TokenHasher
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.properties.TokenProperties
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.rollingPaper.port.inbound.RollingPaperLoginResult
import core.domain.rollingPaper.port.inbound.RollingPaperLoginUseCase
import core.domain.security.oauth.dto.OAuthAttributes
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 롤링페이퍼 외부인 로그인 서비스.
 *
 * 코어 회원 로그인([core.application.member.application.service.MemberLoginService])과 완전히 분리된 경로다.
 * - `members` / `member_oauth` / `member_roles` / `member_teams` 테이블을 건드리지 않는다.
 * - 역할·팀·기수 활동 등 디퍼 개념이 없다.
 * - 리프레시 토큰은 `refresh_tokens.external_member_id` 컬럼에 저장한다(회원과 테이블 공유, 컬럼 분리).
 *
 * 롤페 기능 종료 시 이 파일과 관련 포트([RollingPaperLoginUseCase],
 * [ExternalMemberRefreshTokenPersistencePort])를 삭제하고 `CustomAuthenticationSuccessHandler` 의
 * 분기만 지우면 된다.
 */
@Service
class RollingPaperLoginService(
    private val externalMemberPort: ExternalMemberPersistencePort,
    private val externalMemberRefreshTokenPort: ExternalMemberRefreshTokenPersistencePort,
    private val jwtTokenProvider: JwtTokenProvider,
    private val tokenProperties: TokenProperties,
) : RollingPaperLoginUseCase {
    private val logger = KotlinLogging.logger { }

    @Transactional
    override fun handleLoginSuccess(
        authAttributes: OAuthAttributes,
        deviceId: String?,
    ): RollingPaperLoginResult {
        val provider = authAttributes.getProvider()
        val externalId = authAttributes.getExternalId()

        // 1) 외부인 조회 or 생성. (provider, external_id) UNIQUE 충돌 시 재조회로 복구한다.
        val existing = externalMemberPort.findByProviderAndExternalId(provider, externalId)
        val (externalMember, isNewUser) =
            if (existing != null) {
                existing to false
            } else {
                try {
                    val created =
                        externalMemberPort.save(
                            ExternalMember.of(
                                provider = provider,
                                externalId = externalId,
                                name = authAttributes.getName(),
                                email = authAttributes.getEmail(),
                            ),
                        )
                    created to true
                } catch (ex: DataIntegrityViolationException) {
                    // 동시 생성: 다른 요청이 먼저 저장한 외부인을 재조회해 사용한다(신규 아님).
                    val recovered =
                        externalMemberPort.findByProviderAndExternalId(provider, externalId)
                            ?: throw ex
                    recovered to false
                }
            }

        val externalMemberId =
            requireNotNull(externalMember.id) {
                "저장된 외부인에는 id 가 있어야 한다"
            }

        // 2) 리프레시 토큰 발급 (subject_type=EXTERNAL_MEMBER). 같은 기기의 이전 체인은 정리한다.
        deviceId?.let {
            externalMemberRefreshTokenPort.deleteByExternalMemberIdAndDeviceId(externalMemberId, it)
        }

        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val expiresAt = now.plusSeconds(tokenProperties.expirationTime.refreshToken)
        val jti = UUID.randomUUID().toString()
        val plainToken =
            jwtTokenProvider.generateRefreshToken(
                memberId = externalMemberId.value.toString(),
                loginIdentity = null,
                jti = jti,
                issuedAt = now,
                expiresAt = expiresAt,
                subjectType = SubjectType.EXTERNAL_MEMBER,
            )

        externalMemberRefreshTokenPort.save(
            externalMemberId = externalMemberId,
            tokenHash = TokenHasher.sha256Hex(plainToken),
            deviceId = deviceId,
            issuedAt = now,
            expiresAt = expiresAt,
            tokenJti = jti,
        )

        enforceLimit(externalMemberId)

        return RollingPaperLoginResult(
            refreshToken = plainToken,
            externalMemberId = externalMemberId,
            isNewUser = isNewUser,
        )
    }

    /**
     * 외부인당 활성 토큰 상한. 초과분은 오래된 순으로 폐기한다.
     * 회원 로직([core.application.refreshToken.application.service.RefreshTokenIssueService])과 동일한 상한을 적용한다.
     */
    private fun enforceLimit(externalMemberId: core.domain.externalMember.vo.ExternalMemberId) {
        val active = externalMemberRefreshTokenPort.countActiveByExternalMemberId(externalMemberId)
        if (active <= MAX_TOKENS_PER_EXTERNAL_MEMBER) return

        externalMemberRefreshTokenPort.deleteOldestActiveExcept(externalMemberId, MAX_TOKENS_PER_EXTERNAL_MEMBER)
        logger.info {
            "external member refresh token limit enforced: externalMemberId=${externalMemberId.value} " +
                "before=$active after=$MAX_TOKENS_PER_EXTERNAL_MEMBER"
        }
    }

    companion object {
        private const val MAX_TOKENS_PER_EXTERNAL_MEMBER = 10
    }
}
