package core.application.support

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.coffeeChat.deeper.port.outbound.CoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import core.domain.coffeeChat.request.port.inbound.CoffeeChatRequestHistoryQueryUseCase
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import java.time.DayOfWeek

/**
 * 커피챗 탐색(열어둔 디퍼 목록, 디퍼 명함의 커피챗 정보)과 신청 가능 여부 판정을 Fake 포트 위에 조립한다.
 * 명함 조회·커피챗 설정 조회·판정 컴포넌트는 실제 구현이다.
 * 목록의 대상 조건과 순서는 SQL 이 만들므로 [deepers] 는 받은 인자를 기록하고 정해 둔 결과만 돌려준다.
 * 그 SQL 은 CoffeeChatDeeperMySqlIntegrationTest 가 실제 MySQL 에서 검증한다.
 *
 * [requestHistory] 를 주면 신청 이력 판정 구현이 있는 상태(#858 이후)를, 주지 않으면 지금 상태를 본다.
 */
class CoffeeChatDeeperTestFixture(
    activeCohort: Long = 19L,
    requestHistory: CoffeeChatRequestHistoryQueryUseCase? = null,
) {
    val cohortId = CohortId(activeCohort)

    /** 현재 기수 활동 자격을 확인한 회원 ID 를 호출 순서대로 남긴다. */
    val eligibilityChecks = mutableListOf<Long>()

    private val eligibleMemberIds = mutableSetOf<Long>()

    /** 활성 기수 조회. 대체 없는 조회와 대체 있는 조회 중 무엇을 불렀는지 [FakeActiveCohortQuery] 가 [cohortQueries] 에 남긴다. */
    val cohortQueries = mutableListOf<String>()
    val cohorts = FakeActiveCohortQuery(cohortQueries).apply { activeCohortId = cohortId }

    val profiles = FakeMemberProfileCardPersistencePort(activeCohort) { eligibilityChecks += it.value }
    val cards = FakeBusinessCardPersistencePort()
    val socialBadges = FakeSocialBadgePersistencePort()
    val settings =
        FakeCoffeeChatSettingPersistencePort(
            isCurrentCohortMember = { memberId, cohort -> cohort == cohortId && memberId.value in eligibleMemberIds },
        )
    val deepers = FakeCoffeeChatDeeperPersistencePort()

    val settingQueryService = CoffeeChatSettingQueryService(settings, cohorts)
    val businessCardQueryService =
        BusinessCardQueryService(
            cards,
            socialBadges,
            MemberProfileCardQueryService(profiles, cohorts),
            profiles,
            cohorts,
        )
    val eligibilityChecker =
        CoffeeChatRequestEligibilityChecker(settingQueryService, profiles, cards, cohorts, requestHistory)
    val queryService =
        CoffeeChatDeeperQueryService(
            coffeeChatDeeperPersistencePort = deepers,
            memberProfileCardPersistencePort = profiles,
            cohortQueryUseCase = cohorts,
            businessCardQueryService = businessCardQueryService,
            coffeeChatSettingQueryUseCase = settingQueryService,
            coffeeChatRequestEligibilityChecker = eligibilityChecker,
        )

    /**
     * 현재 기수 활동 회원을 만든다. 기본은 명함을 등록하고 커피챗을 열어 둔 상태다.
     * [open] 이 null 이면 이번 기수에 설정을 저장한 적이 없는 회원이다.
     */
    fun deeper(
        memberId: Long,
        name: String = "디퍼$memberId",
        teamNumber: Int? = 3,
        part: MemberPart? = MemberPart.SERVER,
        card: Boolean = true,
        open: Boolean? = true,
        availableTimes: List<CoffeeChatAvailableTime> = listOf(MONDAY_EVENING),
    ): MemberId {
        val id = MemberId(memberId)
        eligibleMemberIds += memberId
        profiles.put(MemberProfileCard(memberId = memberId, name = name, teamNumber = teamNumber, part = part))
        if (card) registerCard(id, name)
        if (open != null) setting(id, cohortId, open, availableTimes)
        return id
    }

    /** 회원의 명함을 등록한다. 명함 없이 만든 회원([deeper] 의 card = false)이 나중에 등록하는 상황에 쓴다. */
    fun registerCard(
        memberId: MemberId,
        name: String = "디퍼${memberId.value}",
    ) {
        cards.save(
            BusinessCard.create(
                memberId = memberId,
                affiliationType = BusinessCardAffiliationType.EMPLOYED,
                affiliationName = "디프만",
                introduction = "$name 입니다",
                interests = listOf("커피"),
            ),
        )
    }

    /** 등록된 명함을 비공개로 바꾼다. 커피챗 설정은 그대로 두어, 열린 설정이 남은 상태에서도 막히는지 볼 수 있게 한다. */
    fun hideCard(memberId: MemberId) {
        checkNotNull(cards.changeVisibility(memberId, isPublic = false))
    }

    /** 회원의 [cohort] 기수 설정을 그대로 넣는다. 이전 기수에 남은 설정을 만들 때도 쓴다. */
    fun setting(
        memberId: MemberId,
        cohort: CohortId,
        open: Boolean,
        availableTimes: List<CoffeeChatAvailableTime> = listOf(MONDAY_EVENING),
    ) {
        settings.save(CoffeeChatSetting.restore(memberId, cohort, open, availableTimes))
    }

    /**
     * 활성 기수를 없앤다. 기수 행은 남아 있어 대체가 있는 활성 기수 조회는 여전히 [cohortId] 를 돌려주고,
     * 회원의 그 기수 활동 자격·명함·설정도 그대로다.
     */
    fun deactivateAllCohorts() {
        cohorts.latestCohortId = cohortId
        cohorts.activeCohortId = null
    }

    /** 명함·설정은 남긴 채 현재 기수 활동 자격만 잃게 한다(활동 정지, 역할 미배정 등). */
    fun loseEligibility(memberId: MemberId) {
        eligibleMemberIds -= memberId.value
        profiles.remove(memberId.value)
    }

    companion object {
        val MONDAY_EVENING: CoffeeChatAvailableTime =
            CoffeeChatAvailableTime.of(setOf(DayOfWeek.MONDAY), 19 * 60, 21 * 60, "강남역 근처면 좋아요")
        val SUNDAY_LAST_SLOT: CoffeeChatAvailableTime =
            CoffeeChatAvailableTime.of(setOf(DayOfWeek.SUNDAY), 23 * 60 + 30, 24 * 60, null)
    }
}

/**
 * 받은 조회 인자를 [calls] 에 남기고 [result] 를 그대로 돌려준다.
 * 대상 조건·파트 순환 정렬·전체 수는 SQL 이 만들므로 흉내 내지 않는다(MySQL 통합 테스트에서 검증).
 */
class FakeCoffeeChatDeeperPersistencePort : CoffeeChatDeeperPersistencePort {
    data class Call(
        val cohortId: CohortId,
        val viewerId: MemberId,
        val part: MemberPart?,
        val offset: Long,
        val limit: Int,
    )

    val calls = mutableListOf<Call>()
    var result = CoffeeChatDeeperPage(totalCount = 0, deepers = emptyList())

    @Synchronized
    override fun findOpenDeepers(
        cohortId: CohortId,
        viewerId: MemberId,
        part: MemberPart?,
        offset: Long,
        limit: Int,
    ): CoffeeChatDeeperPage {
        calls += Call(cohortId, viewerId, part, offset, limit)
        return result
    }
}

/** 신청 이력 판정 구현을 흉내 낸다. 불린 인자를 [calls] 에 남기고 [result] 를 돌려준다. */
class FakeCoffeeChatRequestHistoryQuery(
    var result: CoffeeChatRequestEligibility = CoffeeChatRequestEligibility.requestable(),
) : CoffeeChatRequestHistoryQueryUseCase {
    val calls = mutableListOf<Pair<MemberId, MemberId>>()

    @Synchronized
    override fun judgeByHistory(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility {
        calls += requesterId to targetId
        return result
    }
}
