package core.application.security.oauth.token

import core.application.refreshToken.application.support.TokenHasher
import core.application.security.properties.TokenProperties
import core.domain.auth.vo.SubjectType
import core.domain.authorization.port.inbound.RoleQueryUseCase
import core.domain.member.enums.LoginMethod
import core.domain.member.vo.LoginIdentity
import core.domain.member.vo.MemberId
import io.jsonwebtoken.Claims
import io.jsonwebtoken.JwtBuilder
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.io.Decoders
import io.jsonwebtoken.security.Keys
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.userdetails.User
import org.springframework.stereotype.Component
import java.util.Date
import java.util.UUID
import javax.crypto.SecretKey

@Component
class JwtTokenProvider(
    private val tokenProperties: TokenProperties,
    private val roleQueryUseCase: RoleQueryUseCase,
) {
    fun generateAccessToken(
        memberId: String,
        loginIdentity: LoginIdentity?,
        sessionTokenHash: String? = null,
        subjectType: SubjectType = SubjectType.MEMBER,
    ): String =
        generateToken(
            memberId = memberId,
            expirationTime = tokenProperties.expirationTime.accessToken,
            loginIdentity = loginIdentity,
            sessionTokenHash = sessionTokenHash,
            subjectType = subjectType,
        )

    fun generateAccessTokenWithPermissions(
        memberId: String,
        permissions: List<SimpleGrantedAuthority>,
        loginIdentity: LoginIdentity?,
        subjectType: SubjectType = SubjectType.MEMBER,
    ): String {
        val currentTimeMillis = System.currentTimeMillis()
        val now = Date(currentTimeMillis)
        val expiration = Date(currentTimeMillis + tokenProperties.expirationTime.accessToken * 1000)
        val secretKey = getSigningKey()

        return Jwts
            .builder()
            .subject(memberId)
            .claim("permissions", permissions.map { it.authority }) // Store permissions in token
            .withLoginIdentity(loginIdentity)
            .withSubjectType(subjectType)
            .issuedAt(now)
            .expiration(expiration)
            .signWith(secretKey)
            .compact()
    }

    /**
     * 리프레시 토큰은 매번 서로 다른 값이어야 한다.
     *
     * subject 와 초 단위 iat/exp 만으로 서명하면 같은 초에 같은 회원에게 발급한 두 토큰이
     * 바이트 단위로 동일해진다. 그러면 회전이 이전 토큰과 같은 token_hash 를 만들어
     * uk_rt_token_hash 유니크 제약을 위반하고, 재사용 탐지도 새 토큰을 회전된 토큰으로 오인한다.
     * jti 로 발급 건마다 고유성을 준다.
     *
     * 웹 OAuth 로그인은 리프레시 토큰만 내려주고 액세스 토큰은 재발급으로 받는다.
     * 그래서 로그인 계정을 리프레시 토큰에도 담아 두어야 재발급 이후까지 이어진다.
     */
    fun generateRefreshToken(
        memberId: String,
        loginIdentity: LoginIdentity?,
        subjectType: SubjectType = SubjectType.MEMBER,
    ): String {
        val now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
        return generateRefreshToken(
            memberId = memberId,
            loginIdentity = loginIdentity,
            jti = UUID.randomUUID().toString(),
            issuedAt = now,
            expiresAt = now.plusSeconds(tokenProperties.expirationTime.refreshToken),
            subjectType = subjectType,
        )
    }

    /** Persist the exact claims needed to reproduce a rotation successor without storing plaintext. */
    fun generateRefreshToken(
        memberId: String,
        loginIdentity: LoginIdentity?,
        jti: String,
        issuedAt: java.time.Instant,
        expiresAt: java.time.Instant,
        subjectType: SubjectType = SubjectType.MEMBER,
    ): String =
        Jwts.builder()
            .id(jti)
            .subject(memberId)
            .withLoginIdentity(loginIdentity)
            .withSubjectType(subjectType)
            .issuedAt(Date.from(issuedAt))
            .expiration(Date.from(expiresAt))
            .signWith(getSigningKey())
            .compact()

    fun generateToken(
        memberId: String,
        expirationTime: Long,
        loginIdentity: LoginIdentity?,
        sessionTokenHash: String? = null,
        subjectType: SubjectType = SubjectType.MEMBER,
    ): String {
        val currentTimeMillis = System.currentTimeMillis()
        val now = Date(currentTimeMillis)
        val expiration = Date(currentTimeMillis + expirationTime * 1000)
        val secretKey = getSigningKey()

        return Jwts
            .builder()
            .subject(memberId)
            .withLoginIdentity(loginIdentity)
            .withSubjectType(subjectType)
            .apply { sessionTokenHash?.let { claim(SESSION_CLAIM, it) } }
            .issuedAt(now)
            .expiration(expiration)
            .signWith(secretKey)
            .compact()
    }

    fun getAuthentication(token: String?): Authentication = getAuthentication(token, getMemberId(token))

    fun getAuthentication(
        token: String?,
        memberId: Long,
    ): Authentication {
        val permissions =
            roleQueryUseCase
                .getPermissionsByMemberId(MemberId(memberId))
                .map { SimpleGrantedAuthority(it) }

        return UsernamePasswordAuthenticationToken(
            User(memberId.toString(), "", permissions),
            token,
            permissions,
        )
    }

    /**
     * 외부인(롤링페이퍼) 토큰용 Authentication. 권한(authorities) 은 비어 있다.
     * `hasAuthority('read:member')` 같은 회원 권한 검사에는 걸리지 않고,
     * `isAuthenticated()` 수준의 보호만 통과한다.
     */
    fun getExternalMemberAuthentication(
        token: String?,
        externalMemberId: Long,
    ): Authentication =
        UsernamePasswordAuthenticationToken(
            User(externalMemberId.toString(), "", emptyList()),
            token,
            emptyList(),
        )

    fun validateToken(token: String?): Boolean =
        try {
            Jwts
                .parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
            true
        } catch (e: Exception) {
            false
        }

    fun isRefreshToken(token: String): Boolean = !getClaims(token).id.isNullOrBlank()

    fun getIssuedAt(token: String): java.time.Instant? = getClaims(token).issuedAt?.toInstant()

    fun getMemberId(token: String?): Long {
        val claims = getClaims(token)
        return claims.subject.toLong()
    }

    /**
     * 토큰 소유자 타입을 반환한다. claim 이 없으면(배포 전 발급분) [SubjectType.MEMBER] 로 간주한다.
     * 외부인 토큰이 회원 id 로 해석되는 것을 막기 위해 [core.application.security.resolver.CurrentMemberIdArgumentResolver] 등
     * 모든 subject 사용 지점에서 이 값을 확인해야 한다.
     */
    fun getSubjectType(token: String?): SubjectType {
        val claims = getClaims(token)
        val raw = claims[SubjectType.CLAIM_NAME] as? String
        return SubjectType.fromOrDefault(raw)
    }

    /** 로그인 계정 클레임이 없는 토큰(배포 전 발급분)이면 null 을 반환한다. */
    fun getLoginIdentity(token: String?): LoginIdentity? {
        return loginIdentity(getClaims(token))
    }

    fun getSessionIdentity(token: String): LoginIdentity? {
        val claims = getClaims(token)
        val identity = loginIdentity(claims) ?: return null
        val hash = if (claims.id.isNullOrBlank()) claims[SESSION_CLAIM] as? String else TokenHasher.sha256Hex(token)
        return identity.copy(sessionTokenHash = hash)
    }

    private fun loginIdentity(claims: Claims): LoginIdentity? {
        val method = LoginMethod.fromOrNull(claims[LOGIN_METHOD_CLAIM] as? String) ?: return null
        val accountId = (claims[LOGIN_ACCOUNT_ID_CLAIM] as? Number)?.toLong() ?: return null
        return LoginIdentity(method, accountId)
    }

    private fun JwtBuilder.withLoginIdentity(loginIdentity: LoginIdentity?): JwtBuilder =
        apply {
            loginIdentity?.let {
                claim(LOGIN_METHOD_CLAIM, it.method.name)
                claim(LOGIN_ACCOUNT_ID_CLAIM, it.accountId)
            }
        }

    /**
     * 모든 신규 발급 토큰에 소유자 타입을 명시한다.
     * 하위 호환을 위해 기본값은 [SubjectType.MEMBER] 이므로 기존 호출부는 코드 변경 없이 동일 동작한다.
     */
    private fun JwtBuilder.withSubjectType(subjectType: SubjectType): JwtBuilder =
        apply { claim(SubjectType.CLAIM_NAME, subjectType.name) }

    private fun getClaims(token: String?): Claims =
        Jwts
            .parser()
            .verifyWith(getSigningKey())
            .build()
            .parseSignedClaims(token)
            .payload

    private fun getSigningKey(): SecretKey {
        val keyBytes = Decoders.BASE64.decode(tokenProperties.secretKey)
        return Keys.hmacShaKeyFor(keyBytes)
    }

    companion object {
        private const val SESSION_CLAIM = "refreshSession"
        private const val LOGIN_METHOD_CLAIM = "loginMethod"
        private const val LOGIN_ACCOUNT_ID_CLAIM = "loginAccountId"
    }
}
