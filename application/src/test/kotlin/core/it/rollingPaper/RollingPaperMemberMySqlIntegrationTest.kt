package core.it.rollingPaper

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional

/**
 * 롤링페이퍼 참여자·외부인 테이블이 실제 MySQL 에서 설계대로 동작하는지 검증한다.
 * - 회원/외부인/slug 로 조회된다.
 * - 회원 id 와 외부인 id 가 같은 숫자여도 서로 다른 참여자로 구분된다(id 칸 2개 설계).
 * - UNIQUE(member_id)·UNIQUE(invite_slug)·UNIQUE(provider, external_id) 가 중복을 거부한다(1인 1행).
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMemberMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperMemberMySqlIntegrationTest {
    @Autowired lateinit var participants: RollingPaperMemberPersistencePort

    @Autowired lateinit var externals: ExternalMemberPersistencePort

    @Test
    @Transactional
    fun `회원 참여자와 외부인 참여자를 회원·외부인·slug 로 조회한다`() {
        val member = participants.save(RollingPaperMember.ofMember(MemberId(10), "memberslug000001"))
        val external = participants.save(RollingPaperMember.ofExternal(ExternalMemberId(20), "externalslug0001"))

        assertThat(participants.findByMemberId(MemberId(10))?.id).isEqualTo(member.id)
        assertThat(participants.findByExternalMemberId(ExternalMemberId(20))?.id).isEqualTo(external.id)
        assertThat(participants.findByInviteSlug("memberslug000001")?.id).isEqualTo(member.id)
        assertThat(participants.findByInviteSlug("externalslug0001")?.id).isEqualTo(external.id)
        // 없는 값은 null
        assertThat(participants.findByMemberId(MemberId(999))).isNull()
        assertThat(participants.findByInviteSlug("nope000000000000")).isNull()
    }

    @Test
    @Transactional
    fun `회원 id 와 외부인 id 가 같은 숫자여도 서로 다른 참여자로 구분된다`() {
        val member = participants.save(RollingPaperMember.ofMember(MemberId(2), "member002slug001"))
        val external = participants.save(RollingPaperMember.ofExternal(ExternalMemberId(2), "external2slug001"))

        assertThat(member.id).isNotEqualTo(external.id)

        val byMember = participants.findByMemberId(MemberId(2))
        val byExternal = participants.findByExternalMemberId(ExternalMemberId(2))
        assertThat(byMember?.id).isEqualTo(member.id)
        assertThat(byMember?.externalMemberId).isNull()
        assertThat(byExternal?.id).isEqualTo(external.id)
        assertThat(byExternal?.memberId).isNull()
    }

    @Test
    @Transactional
    fun `같은 회원으로 두 번 저장하면 UNIQUE 로 거부된다`() {
        participants.save(RollingPaperMember.ofMember(MemberId(5), "dupmemberslug001"))

        assertThatThrownBy {
            participants.save(RollingPaperMember.ofMember(MemberId(5), "dupmemberslug002"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @Transactional
    fun `같은 slug 로 저장하면 UNIQUE 로 거부된다`() {
        participants.save(RollingPaperMember.ofMember(MemberId(6), "sharedslug000001"))

        assertThatThrownBy {
            participants.save(RollingPaperMember.ofExternal(ExternalMemberId(6), "sharedslug000001"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @Transactional
    fun `외부인을 저장하고 provider 와 externalId 로 조회하며 중복은 거부된다`() {
        externals.save(ExternalMember.of(OAuthProvider.KAKAO, "kakao-100", "가람", "garam@example.com"))

        val found = externals.findLockedByProviderAndExternalId(OAuthProvider.KAKAO, "kakao-100")
        assertThat(externals.findByIdForShare(requireNotNull(found?.id))?.name).isEqualTo("가람")
        assertThat(found?.name).isEqualTo("가람")
        assertThat(found?.email).isEqualTo("garam@example.com")
        // 다른 provider 는 매칭되지 않는다
        assertThat(externals.findLockedByProviderAndExternalId(OAuthProvider.APPLE, "kakao-100")).isNull()

        assertThatThrownBy {
            externals.save(ExternalMember.of(OAuthProvider.KAKAO, "kakao-100", "또가람", null))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
