package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.memberProfile.application.exception.DuplicateSocialBadgeTypeException
import core.application.memberProfile.application.exception.InvalidSocialBadgeUrlException
import core.application.memberProfile.application.exception.SocialBadgeNotFoundException
import core.application.memberProfile.presentation.request.SocialBadgeItemRequest
import core.application.support.FakeSocialBadgePersistencePort
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SocialBadgeCommandServiceTest {
    private lateinit var port: FakeSocialBadgePersistencePort
    private lateinit var service: SocialBadgeCommandService
    private val memberId = MemberId(1L)

    @BeforeEach
    fun setUp() {
        port = FakeSocialBadgePersistencePort()
        service = SocialBadgeCommandService(port)
    }

    @Test
    fun `PUT 세트 교체 시 기존 뱃지를 삭제하고 새 뱃지를 저장한다`() {
        // 초기 데이터
        port.replaceAll(memberId, listOf(SocialBadge.create(memberId, SocialBadgeType.GITHUB, "https://github.com/old")))

        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.LINKEDIN, url = "https://linkedin.com/in/new"),
                SocialBadgeItemRequest(type = SocialBadgeType.INSTAGRAM, url = "https://instagram.com/new"),
            )
        val result = service.replaceAll(memberId, items)

        assertThat(result.badges).hasSize(2)
        assertThat(result.badges.map { it.type }).containsExactly(SocialBadgeType.LINKEDIN, SocialBadgeType.INSTAGRAM)
        assertThat(port.all().map { it.type }).doesNotContain(SocialBadgeType.GITHUB)
    }

    @Test
    fun `GENERAL 타입은 요청에 여러 개 넣어도 모두 저장된다`() {
        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/x"),
                SocialBadgeItemRequest(type = SocialBadgeType.GENERAL, url = "https://a.example.com"),
                SocialBadgeItemRequest(type = SocialBadgeType.GENERAL, url = "https://b.example.com"),
            )

        val result = service.replaceAll(memberId, items)

        assertThat(result.badges).hasSize(3)
        assertThat(result.badges.count { it.type == SocialBadgeType.GENERAL }).isEqualTo(2)
    }

    @Test
    fun `소셜 타입 중복은 409이지만 GENERAL 중복은 허용한다`() {
        val socialDup =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/a"),
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/b"),
            )
        assertThatThrownBy { service.replaceAll(memberId, socialDup) }
            .isInstanceOf(DuplicateSocialBadgeTypeException::class.java)

        val generalDup =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GENERAL, url = "https://a.example.com"),
                SocialBadgeItemRequest(type = SocialBadgeType.GENERAL, url = "https://b.example.com"),
            )
        val result = service.replaceAll(memberId, generalDup)
        assertThat(result.badges).hasSize(2)
    }

    @Test
    fun `PUT body에 같은 type이 중복되면 409 예외를 던진다`() {
        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/a"),
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/b"),
            )

        assertThatThrownBy { service.replaceAll(memberId, items) }
            .isInstanceOf(DuplicateSocialBadgeTypeException::class.java)
    }

    @Test
    fun `PUT body에 빈 리스트를 전달하면 모든 뱃지를 삭제한다`() {
        port.replaceAll(memberId, listOf(SocialBadge.create(memberId, SocialBadgeType.GITHUB, "https://github.com/x")))

        val result = service.replaceAll(memberId, emptyList())

        assertThat(result.badges).isEmpty()
        assertThat(port.all()).isEmpty()
    }

    @Test
    fun `url이 빈 문자열이면 400 예외를 던진다`() {
        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = ""),
            )

        assertThatThrownBy { service.replaceAll(memberId, items) }
            .isInstanceOf(InvalidSocialBadgeUrlException::class.java)
    }

    @Test
    fun `url이 공백만 있는 문자열이면 400 예외를 던진다`() {
        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "   "),
            )

        assertThatThrownBy { service.replaceAll(memberId, items) }
            .isInstanceOf(InvalidSocialBadgeUrlException::class.java)
    }

    @Test
    fun `url이 2048자를 초과하면 400 예외를 던진다`() {
        val longUrl = "https://" + "a".repeat(2048)
        val items =
            listOf(
                SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = longUrl),
            )

        assertThatThrownBy { service.replaceAll(memberId, items) }
            .isInstanceOf(InvalidSocialBadgeUrlException::class.java)
    }

    @Test
    fun `존재하는 type 삭제 시 성공한다`() {
        port.replaceAll(memberId, listOf(SocialBadge.create(memberId, SocialBadgeType.GITHUB, "https://github.com/x")))

        service.deleteByType(memberId, SocialBadgeType.GITHUB)

        assertThat(port.all()).isEmpty()
    }

    @Test
    fun `없는 type 삭제 시 404 예외를 던진다`() {
        assertThatThrownBy { service.deleteByType(memberId, SocialBadgeType.GITHUB) }
            .isInstanceOf(SocialBadgeNotFoundException::class.java)
    }

    @Test
    fun `type이 null인 항목이 있으면 400 예외를 던진다`() {
        val items =
            listOf(
                SocialBadgeItemRequest(type = null, url = "https://github.com/x"),
            )

        assertThatThrownBy { service.replaceAll(memberId, items) }
            .isInstanceOf(BusinessException::class.java)
    }
}
