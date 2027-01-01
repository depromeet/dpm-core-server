package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.support.BusinessCardTestFixture
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

class BusinessCardCommandServiceTest {
    private val fixture = BusinessCardTestFixture()
    private val service = fixture.commandService
    private val me = fixture.deeper(1, name = "가람", teamNumber = 3, part = MemberPart.SERVER)

    private fun request(
        affiliationType: BusinessCardAffiliationType? = null,
        affiliationName: String? = null,
        introduction: String? = null,
        interests: List<String?>? = emptyList(),
    ) = BusinessCardSaveRequest(affiliationType, affiliationName, introduction, interests)

    private fun assertRejected(
        request: BusinessCardSaveRequest,
        code: BusinessCardExceptionCode,
    ) {
        assertThatThrownBy { service.saveMyBusinessCard(me, request) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(code.code)
            }
    }

    @Test
    fun `처음 저장하면 명함이 등록되고 이름·기수·팀·파트는 회원 활동 정보에서 채운다`() {
        val response =
            service.saveMyBusinessCard(
                me,
                request(BusinessCardAffiliationType.EMPLOYED, "디프만", "서버 개발자입니다", listOf("백엔드", "커피")),
            )

        assertThat(response.registered).isTrue()
        assertThat(response.memberId).isEqualTo(1)
        assertThat(response.name).isEqualTo("가람")
        assertThat(response.cohort).isEqualTo("19")
        assertThat(response.teamNumber).isEqualTo(3)
        assertThat(response.part).isEqualTo(MemberPart.SERVER)
        assertThat(response.affiliationType).isEqualTo(BusinessCardAffiliationType.EMPLOYED)
        assertThat(response.affiliationName).isEqualTo("디프만")
        assertThat(response.introduction).isEqualTo("서버 개발자입니다")
        assertThat(response.interests).containsExactly("백엔드", "커피")
        assertThat(fixture.cards.all()).hasSize(1)
    }

    @Test
    fun `다시 저장하면 같은 명함을 덮어쓰고 관심사는 전부 교체한다`() {
        service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, "디프만", "처음 소개", listOf("백엔드", "커피", "러닝")))

        val response =
            service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.ENROLLED, "디프만대학교", "바꾼 소개", listOf("러닝", "독서")))

        assertThat(response.affiliationType).isEqualTo(BusinessCardAffiliationType.ENROLLED)
        assertThat(response.affiliationName).isEqualTo("디프만대학교")
        assertThat(response.introduction).isEqualTo("바꾼 소개")
        assertThat(response.interests).containsExactly("러닝", "독서")
        val stored = fixture.cards.all().single()
        assertThat(stored.memberId).isEqualTo(me)
        assertThat(stored.interests).containsExactly("러닝", "독서")
    }

    @Test
    fun `모든 항목을 비워 저장할 수 있고 그래도 등록된 명함이다`() {
        service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, "디프만", "소개", listOf("백엔드")))

        val response = service.saveMyBusinessCard(me, request())

        assertThat(response.registered).isTrue()
        assertThat(response.affiliationType).isNull()
        assertThat(response.affiliationName).isNull()
        assertThat(response.introduction).isNull()
        assertThat(response.interests).isEmpty()
    }

    @Test
    fun `소속명·소개의 앞뒤 공백은 제거하고 공백뿐이면 비어 있는 것으로 저장한다`() {
        val trimmed =
            service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, "  디프만  ", "\n 소개 첫 줄\n둘째 줄 \n"))
        assertThat(trimmed.affiliationName).isEqualTo("디프만")
        assertThat(trimmed.introduction).isEqualTo("소개 첫 줄\n둘째 줄")

        val blank = service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.ENROLLED, "   ", " \n\t "))
        assertThat(blank.affiliationType).isEqualTo(BusinessCardAffiliationType.ENROLLED)
        assertThat(blank.affiliationName).isNull()
        assertThat(blank.introduction).isNull()
    }

    @Test
    fun `소속 구분과 소속명은 한쪽만 보내도 저장된다`() {
        val nameOnly = service.saveMyBusinessCard(me, request(affiliationName = "디프만"))
        assertThat(nameOnly.affiliationType).isNull()
        assertThat(nameOnly.affiliationName).isEqualTo("디프만")

        val typeOnly = service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.ENROLLED))
        assertThat(typeOnly.affiliationType).isEqualTo(BusinessCardAffiliationType.ENROLLED)
        assertThat(typeOnly.affiliationName).isNull()
    }

    @Test
    fun `소속명은 기술적 한도까지 저장되고 넘으면 400-01 이다`() {
        val max = "가".repeat(BusinessCard.MAX_AFFILIATION_NAME_LENGTH)
        assertThat(service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, max)).affiliationName).isEqualTo(max)

        assertRejected(request(BusinessCardAffiliationType.EMPLOYED, max + "가"), BusinessCardExceptionCode.AFFILIATION_NAME_TOO_LONG)
        // 소속 구분이 없어도 길이 한도는 같다.
        assertRejected(request(affiliationName = max + "가"), BusinessCardExceptionCode.AFFILIATION_NAME_TOO_LONG)
    }

    @Test
    fun `소개는 300자까지 저장되고 301자는 400-02 이다`() {
        val max = "가".repeat(300)
        assertThat(service.saveMyBusinessCard(me, request(introduction = max)).introduction).isEqualTo(max)

        assertRejected(request(introduction = max + "가"), BusinessCardExceptionCode.INTRODUCTION_TOO_LONG)
        assertThat(fixture.cards.all().single().introduction).isEqualTo(max)
    }

    @Test
    fun `소개 글자 수는 앞뒤 공백을 뺀 코드포인트로 센다`() {
        // 이모지 하나는 UTF-16 으로 2칸이지만 한 글자로 센다(VARCHAR 기준과 같다).
        val emoji = "😀".repeat(300)
        assertThat(service.saveMyBusinessCard(me, request(introduction = "  $emoji  ")).introduction).isEqualTo(emoji)

        assertRejected(request(introduction = emoji + "😀"), BusinessCardExceptionCode.INTRODUCTION_TOO_LONG)
    }

    @Test
    fun `관심사는 앞뒤 공백을 제거하고 보낸 순서를 유지한다`() {
        val response = service.saveMyBusinessCard(me, request(interests = listOf(" 커피 ", "백엔드", "Kotlin", "kotlin")))

        // 대소문자가 다른 값은 서로 다른 관심사로 본다.
        assertThat(response.interests).containsExactly("커피", "백엔드", "Kotlin", "kotlin")
    }

    @Test
    fun `관심사에 공백뿐인 값이나 null 이 있으면 400-03 이다`() {
        assertRejected(request(interests = listOf("커피", "   ")), BusinessCardExceptionCode.INVALID_INTEREST)
        assertRejected(request(interests = listOf("")), BusinessCardExceptionCode.INVALID_INTEREST)
        assertRejected(request(interests = listOf("커피", null)), BusinessCardExceptionCode.INVALID_INTEREST)
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `관심사 한 개의 길이는 기술적 한도까지 저장되고 넘으면 400-03 이다`() {
        val max = "가".repeat(BusinessCard.MAX_INTEREST_LENGTH)
        assertThat(service.saveMyBusinessCard(me, request(interests = listOf(max))).interests).containsExactly(max)

        assertRejected(request(interests = listOf(max + "가")), BusinessCardExceptionCode.INVALID_INTEREST)
    }

    @Test
    fun `앞뒤 공백을 뺀 값이 같은 관심사가 둘 이상이면 400-04 이다`() {
        assertRejected(request(interests = listOf("커피", "백엔드", " 커피 ")), BusinessCardExceptionCode.DUPLICATE_INTEREST)
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `관심사 개수는 기술적 한도까지 저장되고 넘으면 400-05 이다`() {
        val max = (1..BusinessCard.MAX_INTEREST_COUNT).map { "관심사$it" }
        assertThat(service.saveMyBusinessCard(me, request(interests = max)).interests).isEqualTo(max)

        assertRejected(request(interests = max + "하나 더"), BusinessCardExceptionCode.TOO_MANY_INTERESTS)
    }

    @Test
    fun `검증에 실패하면 기존 명함은 그대로다`() {
        service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, "디프만", "소개", listOf("커피")))

        assertRejected(
            request(BusinessCardAffiliationType.ENROLLED, "학교", "바꾼 소개", listOf("러닝", "러닝")),
            BusinessCardExceptionCode.DUPLICATE_INTEREST,
        )

        val stored = fixture.cards.all().single()
        assertThat(stored.affiliationType).isEqualTo(BusinessCardAffiliationType.EMPLOYED)
        assertThat(stored.affiliationName).isEqualTo("디프만")
        assertThat(stored.introduction).isEqualTo("소개")
        assertThat(stored.interests).containsExactly("커피")
    }

    @Test
    fun `저장은 본인 명함에만 반영되고 다른 회원의 명함은 바뀌지 않는다`() {
        val other = fixture.deeper(2, name = "나래")
        service.saveMyBusinessCard(other, request(BusinessCardAffiliationType.ENROLLED, "디프만대학교", "나래 소개", listOf("디자인")))

        service.saveMyBusinessCard(me, request(BusinessCardAffiliationType.EMPLOYED, "디프만", "가람 소개", listOf("백엔드")))

        val stored = fixture.cards.all().associateBy { it.memberId }
        assertThat(stored).hasSize(2)
        assertThat(stored.getValue(other).introduction).isEqualTo("나래 소개")
        assertThat(stored.getValue(other).interests).containsExactly("디자인")
        assertThat(stored.getValue(me).introduction).isEqualTo("가람 소개")
    }

    @Test
    fun `회원 행을 잠근 뒤에 자격을 확인하고 그 다음에 저장한다`() {
        service.saveMyBusinessCard(me, request(introduction = "소개"))

        assertThat(fixture.calls).containsExactly("lock:1", "eligibility:1", "save:1")
    }

    @Test
    fun `입력 검증에 실패하면 회원 행을 잠그지 않는다`() {
        assertRejected(request(interests = listOf("커피", "커피")), BusinessCardExceptionCode.DUPLICATE_INTEREST)

        assertThat(fixture.calls).isEmpty()
    }

    @Test
    fun `회원 행이 없으면(영구 삭제) MEMBER-404-04 이고 자격 조회와 저장을 하지 않는다`() {
        service.saveMyBusinessCard(me, request(introduction = "지우기 전"))
        fixture.purge(me)
        fixture.calls.clear()

        assertNotFound(me)

        assertThat(fixture.calls).containsExactly("lock:1")
    }

    @Test
    fun `회원 행은 있지만 현재 기수 활동 회원이 아니면 MEMBER-404-04 이고 기존 명함을 바꾸지 않는다`() {
        service.saveMyBusinessCard(me, request(introduction = "정지 전"))
        fixture.loseEligibility(me)
        fixture.calls.clear()

        assertNotFound(me)

        assertThat(fixture.calls).containsExactly("lock:1", "eligibility:1")
        assertThat(fixture.cards.all().single().introduction).isEqualTo("정지 전")
    }

    @Test
    fun `등록된 적 없는 회원 ID 로는 MEMBER-404-04 이고 저장하지 않는다`() {
        assertNotFound(MemberId(99))

        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `비공개로 둔 명함의 내용을 다시 저장해도 비공개가 유지된다`() {
        assertThat(service.saveMyBusinessCard(me, request(introduction = "처음")).isPublic).isTrue()

        assertThat(service.changeMyVisibility(me, isPublic = false).isPublic).isFalse()
        val saved = service.saveMyBusinessCard(me, request(introduction = "수정"))

        assertThat(saved.isPublic).isFalse()
        assertThat(saved.introduction).isEqualTo("수정")
        assertThat(service.changeMyVisibility(me, isPublic = false).isPublic).isFalse()
        assertThat(service.changeMyVisibility(me, isPublic = true).introduction).isEqualTo("수정")
    }

    @Test
    fun `공개 여부 변경도 회원 행을 잠근 뒤에 자격을 확인한다`() {
        service.saveMyBusinessCard(me, request(introduction = "소개"))
        fixture.calls.clear()

        service.changeMyVisibility(me, isPublic = false)

        assertThat(fixture.calls).containsExactly("lock:1", "eligibility:1", "closeAll:1")
    }

    @Test
    fun `비공개로 바꾸면 열어 둔 커피챗만 닫고 가능한 시간은 남기며 다시 공개해도 열지 않는다`() {
        val other = fixture.deeper(2)
        service.saveMyBusinessCard(me, request(introduction = "소개"))
        val time = CoffeeChatAvailableTime.of(setOf(DayOfWeek.MONDAY), 19 * 60, 21 * 60, null)
        listOf(me, other).forEach { fixture.settings.save(CoffeeChatSetting.restore(it, COHORT, true, listOf(time))) }

        service.changeMyVisibility(me, isPublic = true)
        assertThat(fixture.settings.stored(me, COHORT)?.isOpen).isTrue()

        service.changeMyVisibility(me, isPublic = false)
        assertThat(fixture.settings.stored(me, COHORT)?.isOpen).isFalse()
        assertThat(fixture.settings.stored(me, COHORT)?.availableTimes).hasSize(1)
        assertThat(fixture.settings.stored(other, COHORT)?.isOpen).isTrue()

        service.changeMyVisibility(me, isPublic = true)
        assertThat(fixture.settings.stored(me, COHORT)?.isOpen).isFalse()
    }

    @Test
    fun `명함이 없거나 자격이 없으면 공개 여부를 바꿀 수 없다`() {
        assertVisibilityRejected(me, BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.code)
        service.saveMyBusinessCard(me, request(introduction = "소개"))
        fixture.loseEligibility(me)
        assertVisibilityRejected(me, MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code)
        assertVisibilityRejected(MemberId(99), MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code)

        assertThat(fixture.cards.all().single().isPublic).isTrue()
    }

    private companion object {
        val COHORT = CohortId(19L)
    }

    private fun assertVisibilityRejected(
        memberId: MemberId,
        code: String,
    ) {
        assertThatThrownBy { service.changeMyVisibility(memberId, isPublic = false) }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).isEqualTo(code) }
    }

    private fun assertNotFound(memberId: MemberId) {
        assertThatThrownBy { service.saveMyBusinessCard(memberId, request(introduction = "소개")) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code)
            }
    }

    @Test
    fun `저장 응답의 소셜 링크는 마이페이지에 등록한 값이고 명함 저장으로 바뀌지 않는다`() {
        fixture.socialBadges.replaceAll(me, listOf(SocialBadge.create(me, SocialBadgeType.GITHUB, "https://github.com/garam")))

        val response = service.saveMyBusinessCard(me, request(introduction = "소개"))

        assertThat(response.socialBadges.map { it.type to it.url }).containsExactly(SocialBadgeType.GITHUB to "https://github.com/garam")
        assertThat(fixture.socialBadges.all()).hasSize(1)
    }
}
