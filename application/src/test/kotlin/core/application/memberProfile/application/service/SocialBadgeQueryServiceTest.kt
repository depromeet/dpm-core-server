package core.application.memberProfile.application.service

import core.application.support.FakeSocialBadgePersistencePort
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SocialBadgeQueryServiceTest {
    private lateinit var port: FakeSocialBadgePersistencePort
    private lateinit var service: SocialBadgeQueryService
    private val memberId = MemberId(1L)

    @BeforeEach
    fun setUp() {
        port = FakeSocialBadgePersistencePort()
        service = SocialBadgeQueryService(port)
    }

    @Test
    fun `소셜뱃지를 저장된 순서대로 반환한다`() {
        port.replaceAll(
            memberId,
            listOf(
                SocialBadge.create(memberId, SocialBadgeType.NOTION, "https://notion.so/x"),
                SocialBadge.create(memberId, SocialBadgeType.INSTAGRAM, "https://instagram.com/x"),
                SocialBadge.create(memberId, SocialBadgeType.GITHUB, "https://github.com/x"),
            ),
        )

        val result = service.getMySocialBadges(memberId)

        assertThat(result.badges.map { it.type })
            .containsExactly(SocialBadgeType.NOTION, SocialBadgeType.INSTAGRAM, SocialBadgeType.GITHUB)
    }

    @Test
    fun `GENERAL 타입은 여러 개여도 모두 저장 순서대로 반환된다`() {
        port.replaceAll(
            memberId,
            listOf(
                SocialBadge.create(memberId, SocialBadgeType.GENERAL, "https://a.example.com"),
                SocialBadge.create(memberId, SocialBadgeType.GITHUB, "https://github.com/x"),
                SocialBadge.create(memberId, SocialBadgeType.GENERAL, "https://b.example.com"),
            ),
        )

        val result = service.getMySocialBadges(memberId)

        assertThat(result.badges.map { it.type })
            .containsExactly(SocialBadgeType.GENERAL, SocialBadgeType.GITHUB, SocialBadgeType.GENERAL)
        assertThat(result.badges.map { it.url })
            .containsExactly("https://a.example.com", "https://github.com/x", "https://b.example.com")
    }

    @Test
    fun `소셜뱃지가 없는 멤버 조회 시 빈 리스트를 반환한다`() {
        val result = service.getMySocialBadges(memberId)

        assertThat(result.badges).isEmpty()
    }

    @Test
    fun `다른 멤버의 뱃지는 조회되지 않는다`() {
        val otherMemberId = MemberId(2L)
        port.replaceAll(
            otherMemberId,
            listOf(SocialBadge.create(otherMemberId, SocialBadgeType.GITHUB, "https://github.com/other")),
        )

        val result = service.getMySocialBadges(memberId)

        assertThat(result.badges).isEmpty()
    }
}
