package core.application.memberProfile.application.service

import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.support.BusinessCardTestFixture
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BusinessCardQueryServiceTest {
    private val fixture = BusinessCardTestFixture()
    private val service = fixture.queryService
    private val me = fixture.deeper(1, name = "가람", teamNumber = 3, part = MemberPart.SERVER)

    private fun save(
        memberId: MemberId,
        affiliationType: BusinessCardAffiliationType? = BusinessCardAffiliationType.EMPLOYED,
        affiliationName: String? = "디프만",
        introduction: String? = "소개",
        interests: List<String> = listOf("백엔드", "커피"),
    ) = fixture.commandService.saveMyBusinessCard(
        memberId,
        BusinessCardSaveRequest(affiliationType, affiliationName, introduction, interests),
    )

    private fun assertCode(
        code: String,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).isEqualTo(code) }
    }

    @Test
    fun `명함을 등록하지 않았으면 내 명함은 registered=false 와 회원 활동 정보만 내려준다`() {
        fixture.socialBadges.replaceAll(me, listOf(SocialBadge.create(me, SocialBadgeType.GITHUB, "https://github.com/garam")))

        val response = service.getMyBusinessCard(me)

        assertThat(response.registered).isFalse()
        assertThat(response.memberId).isEqualTo(1)
        assertThat(response.name).isEqualTo("가람")
        assertThat(response.cohort).isEqualTo("19")
        assertThat(response.teamNumber).isEqualTo(3)
        assertThat(response.part).isEqualTo(MemberPart.SERVER)
        assertThat(response.affiliationType).isNull()
        assertThat(response.affiliationName).isNull()
        assertThat(response.introduction).isNull()
        assertThat(response.interests).isEmpty()
        assertThat(response.socialBadges).hasSize(1)
    }

    @Test
    fun `등록한 내 명함은 registered=true 와 저장한 내용을 내려준다`() {
        save(me)

        val response = service.getMyBusinessCard(me)

        assertThat(response.registered).isTrue()
        assertThat(response.affiliationType).isEqualTo(BusinessCardAffiliationType.EMPLOYED)
        assertThat(response.affiliationName).isEqualTo("디프만")
        assertThat(response.introduction).isEqualTo("소개")
        assertThat(response.interests).containsExactly("백엔드", "커피")
    }

    @Test
    fun `팀·파트가 미배정이면 null 로 내려준다`() {
        val unassigned = fixture.deeper(5, teamNumber = null, part = null)
        save(unassigned)

        assertThat(service.getMyBusinessCard(unassigned).teamNumber).isNull()
        assertThat(service.getBusinessCard(me, unassigned).part).isNull()
    }

    @Test
    fun `현재 기수 활동 회원이 아니면 내 명함 조회는 MEMBER-404-04 다`() {
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code) { service.getMyBusinessCard(MemberId(99)) }
    }

    @Test
    fun `다른 디퍼의 명함은 회원 활동 정보·명함 내용·등록한 소셜 링크를 내려준다`() {
        val other = fixture.deeper(2, name = "나래", teamNumber = 5, part = MemberPart.DESIGN)
        save(other, BusinessCardAffiliationType.ENROLLED, "디프만대학교", "디자이너입니다", listOf("브랜딩", "전시"))
        fixture.socialBadges.replaceAll(
            other,
            listOf(
                SocialBadge.create(other, SocialBadgeType.BEHANCE, "https://behance.net/narae"),
                SocialBadge.create(other, SocialBadgeType.GENERAL, "https://narae.example.com"),
            ),
        )
        // 조회하는 사람(me)의 소셜 링크는 섞이지 않는다.
        fixture.socialBadges.replaceAll(me, listOf(SocialBadge.create(me, SocialBadgeType.GITHUB, "https://github.com/garam")))

        val response = service.getBusinessCard(me, other)

        assertThat(response.memberId).isEqualTo(2)
        assertThat(response.name).isEqualTo("나래")
        assertThat(response.cohort).isEqualTo("19")
        assertThat(response.teamNumber).isEqualTo(5)
        assertThat(response.part).isEqualTo(MemberPart.DESIGN)
        assertThat(response.affiliationType).isEqualTo(BusinessCardAffiliationType.ENROLLED)
        assertThat(response.affiliationName).isEqualTo("디프만대학교")
        assertThat(response.introduction).isEqualTo("디자이너입니다")
        assertThat(response.interests).containsExactly("브랜딩", "전시")
        assertThat(response.socialBadges.map { it.type to it.url })
            .containsExactly(
                SocialBadgeType.BEHANCE to "https://behance.net/narae",
                SocialBadgeType.GENERAL to "https://narae.example.com",
            )
    }

    @Test
    fun `비어 있는 항목은 null 과 빈 리스트로 내려준다`() {
        val other = fixture.deeper(2)
        save(other, affiliationType = null, affiliationName = null, introduction = null, interests = emptyList())

        val response = service.getBusinessCard(me, other)

        assertThat(response.affiliationType).isNull()
        assertThat(response.affiliationName).isNull()
        assertThat(response.introduction).isNull()
        assertThat(response.interests).isEmpty()
        assertThat(response.socialBadges).isEmpty()
    }

    @Test
    fun `대상이 명함을 등록하지 않았으면 BUSINESS_CARD-404-01 이다`() {
        val other = fixture.deeper(2)
        fixture.socialBadges.replaceAll(other, listOf(SocialBadge.create(other, SocialBadgeType.GITHUB, "https://github.com/narae")))

        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.code) { service.getBusinessCard(me, other) }
    }

    @Test
    fun `조회 대상 기준 밖의 회원은 명함이 있어도 MEMBER-404-04 다`() {
        val other = fixture.deeper(2)
        save(other)
        // 탈퇴·활동 정지·기수 종료 등으로 현재 기수 활동 회원에서 빠진 경우
        fixture.profiles.remove(2)

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code) { service.getBusinessCard(me, other) }
    }

    @Test
    fun `없는 회원의 명함은 MEMBER-404-04 다`() {
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code) { service.getBusinessCard(me, MemberId(9_999_999)) }
    }

    @Test
    fun `미리보기는 다른 디퍼가 보는 내 명함과 같다`() {
        save(me)
        fixture.socialBadges.replaceAll(me, listOf(SocialBadge.create(me, SocialBadgeType.GITHUB, "https://github.com/garam")))

        // 미리보기 API 는 본인 ID 로 같은 조회를 쓴다.
        val preview = service.getBusinessCard(me, me)

        assertThat(preview.name).isEqualTo("가람")
        assertThat(preview.introduction).isEqualTo("소개")
        assertThat(preview.interests).containsExactly("백엔드", "커피")
        assertThat(preview.socialBadges).hasSize(1)
    }

    @Test
    fun `명함을 등록하지 않은 채 미리보기를 하면 BUSINESS_CARD-404-01 이다`() {
        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.code) { service.getBusinessCard(me, me) }
    }

    @Test
    fun `비공개 명함은 다른 디퍼에게 미등록과 같은 오류이고 본인은 조회·미리보기를 할 수 있다`() {
        val other = fixture.deeper(2)
        save(me)
        fixture.commandService.changeMyVisibility(me, isPublic = false)

        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.code) { service.getBusinessCard(other, me) }
        assertThat(service.getBusinessCard(me, me).introduction).isEqualTo("소개")
        assertThat(service.getMyBusinessCard(me).isPublic).isFalse()

        fixture.commandService.changeMyVisibility(me, isPublic = true)

        assertThat(service.getBusinessCard(other, me).introduction).isEqualTo("소개")
    }

    @Test
    fun `등록 전의 공개 여부는 null 이고 처음 등록하면 공개다`() {
        assertThat(service.getMyBusinessCard(me).isPublic).isNull()

        save(me)

        assertThat(service.getMyBusinessCard(me).isPublic).isTrue()
    }

    @Test
    fun `조회하는 회원이 현재 기수 활동 회원이 아니면 대상과 무관하게 MEMBER-404-04 다`() {
        val other = fixture.deeper(2)
        save(other)
        fixture.loseEligibility(me)

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code) { service.getBusinessCard(me, other) }
        // 자격 없는 회원에게는 대상의 명함 등록 여부도 알려 주지 않는다.
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code) { service.getBusinessCard(me, fixture.deeper(3)) }
    }

    @Test
    fun `활성 기수가 없으면 다른 디퍼의 명함은 COHORT-404-1 이고 본인 명함은 그대로 보인다`() {
        val other = fixture.deeper(2)
        save(me)
        save(other)
        fixture.cohorts.hasActiveCohort = false

        assertThatThrownBy { service.getBusinessCard(me, other) }.isInstanceOf(CohortNotFoundException::class.java)
        assertThat(service.getBusinessCard(me, me).introduction).isEqualTo("소개")
        assertThat(service.getMyBusinessCard(me).registered).isTrue()
    }
}
