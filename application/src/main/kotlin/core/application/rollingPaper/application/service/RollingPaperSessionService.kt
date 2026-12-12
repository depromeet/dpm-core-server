package core.application.rollingPaper.application.service

import core.application.refreshToken.application.dto.ReissueResult
import core.application.refreshToken.application.exception.TokenInvalidException
import core.application.refreshToken.application.support.TokenHasher
import core.application.security.oauth.token.DeviceIdResolver
import core.application.security.oauth.token.JwtTokenConstant
import core.application.security.oauth.token.JwtTokenInjector
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.oauth.token.JwtTokenResolver
import core.application.security.properties.TokenProperties
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * 외부인(롤링페이퍼) 세션 관리 — 리프레시·로그아웃.
 *
 * 회원 경로([core.application.refreshToken.application.service.RefreshTokenService])의 복잡한 체인(병합·회전 체인)을 쓰지 않고,
 * 외부인은 단일 토큰 로테이션만 수행한다(회원 병합 개념 없음).
 * 롤페 기능 종료 시 이 파일 삭제 + ReissueController·CustomLogoutSuccessHandler 의 외부인 분기만 제거한다.
 */
@Service
class RollingPaperSessionService(
    private val externalMemberPort: ExternalMemberPersistencePort,
    private val externalMemberRefreshTokenPort: ExternalMemberRefreshTokenPersistencePort,
    private val tokenProvider: JwtTokenProvider,
    private val tokenResolver: JwtTokenResolver,
    private val tokenInjector: JwtTokenInjector,
    private val tokenProperties: TokenProperties,
    private val deviceIdResolver: DeviceIdResolver,
) {
    private val logger = KotlinLogging.logger { }

    /**
     * 외부인 리프레시 토큰으로 액세스·리프레시 토큰을 재발급한다.
     * 기존 토큰 행을 삭제하고 새 토큰 행을 삽입한다(회전 체인 없이 단순 교체).
     */
    @Transactional
    fun reissue(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ReissueResult {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val (hash, externalMemberId) =
            resolveValidExternalToken(request, now)
                ?: throw TokenInvalidException()

        val account = externalMemberPort.findByIdForUpdate(externalMemberId)
        if (account == null || account.deletedAt != null) throw TokenInvalidException()
        if (externalMemberRefreshTokenPort.deleteByTokenHashIfExternal(hash) != externalMemberId) {
            throw TokenInvalidException()
        }

        val expiresAt = now.plusSeconds(tokenProperties.expirationTime.refreshToken)
        val jti = UUID.randomUUID().toString()
        val newRefreshToken =
            tokenProvider.generateRefreshToken(
                memberId = externalMemberId.value.toString(),
                loginIdentity = null,
                jti = jti,
                issuedAt = now,
                expiresAt = expiresAt,
                subjectType = SubjectType.EXTERNAL_MEMBER,
            )
        val deviceId = deviceIdResolver.resolve(request, response)

        externalMemberRefreshTokenPort.save(
            externalMemberId = externalMemberId,
            tokenHash = TokenHasher.sha256Hex(newRefreshToken),
            deviceId = deviceId,
            issuedAt = now,
            expiresAt = expiresAt,
            tokenJti = jti,
        )

        val accessToken =
            tokenProvider.generateAccessToken(
                memberId = externalMemberId.value.toString(),
                loginIdentity = null,
                sessionTokenHash = TokenHasher.sha256Hex(newRefreshToken),
                subjectType = SubjectType.EXTERNAL_MEMBER,
            )

        tokenInjector.invalidateAccessToken(response)
        tokenInjector.injectRefreshToken(newRefreshToken, response)

        return ReissueResult(
            accessToken = accessToken,
            refreshToken = newRefreshToken,
            refreshTokenExpiresAt = expiresAt,
        )
    }

    /**
     * 외부인 로그아웃: 요청의 리프레시 토큰이 외부인 세션이면 해당 행을 삭제한다.
     * @return 외부인 세션을 삭제했으면 true. (회원 로그아웃 경로로 넘길지 호출자가 판단)
     */
    @Transactional
    fun destroyExternalDeviceSession(request: HttpServletRequest): Boolean {
        val candidates =
            tokenResolver
                .resolveRefreshTokenCandidatesFromRequest(request)
                .filter { tokenProvider.validateToken(it) }
        for (token in candidates) {
            val subjectType =
                runCatching { tokenProvider.getSubjectType(token) }.getOrDefault(SubjectType.MEMBER)
            if (subjectType != SubjectType.EXTERNAL_MEMBER) continue
            val hash = TokenHasher.sha256Hex(token)
            val removed = externalMemberRefreshTokenPort.deleteByTokenHashIfExternal(hash)
            if (removed != null) {
                logger.info { "external member logout: externalMemberId=${removed.value}" }
                return true
            }
        }
        return false
    }

    /** 명시적 Bearer와 함께 온 다른 계정의 쿠키는 유지한다. */
    fun clearWithdrawnCookies(
        principal: RollingPaperPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        if (principal !is RollingPaperPrincipal.External) return
        for (cookie in request.cookies.orEmpty()) {
            if (cookie.name != "accessToken" && cookie.name != JwtTokenConstant.REFRESH_TOKEN_CAMEL_CASE) continue
            val token = cookie.value
            if (!tokenProvider.validateToken(token)) continue
            val belongsToAccount =
                runCatching {
                    tokenProvider.getSubjectType(token) == SubjectType.EXTERNAL_MEMBER &&
                        tokenProvider.getMemberId(token) == principal.externalMemberId.value
                }.getOrDefault(false)
            if (!belongsToAccount) continue
            when (cookie.name) {
                "accessToken" -> tokenInjector.invalidateAccessToken(response)
                JwtTokenConstant.REFRESH_TOKEN_CAMEL_CASE -> tokenInjector.invalidateRefreshToken(response)
            }
        }
    }

    private data class ValidExternalToken(val hash: String, val externalMemberId: ExternalMemberId)

    private fun resolveValidExternalToken(
        request: HttpServletRequest,
        now: Instant,
    ): ValidExternalToken? {
        val candidates =
            tokenResolver
                .resolveRefreshTokenCandidatesFromRequest(request)
                .filter { tokenProvider.validateToken(it) }
        for (token in candidates) {
            val subjectType =
                runCatching { tokenProvider.getSubjectType(token) }.getOrDefault(SubjectType.MEMBER)
            if (subjectType != SubjectType.EXTERNAL_MEMBER) continue
            val hash = TokenHasher.sha256Hex(token)
            val externalMemberId =
                externalMemberRefreshTokenPort.findExternalMemberIdByTokenHashIfNotRotated(hash, now)
                    ?: continue
            return ValidExternalToken(hash, externalMemberId)
        }
        return null
    }
}
