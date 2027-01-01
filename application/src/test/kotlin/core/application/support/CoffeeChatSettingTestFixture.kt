package core.application.support

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.cohort.application.exception.CohortNotFoundException
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import java.time.DayOfWeek
import java.time.Instant

/**
 * Fake 포트와 실제 커피챗 설정 서비스를 조립한다. [events] 는 회원 행 잠금·활성 기수 조회·자격 확인·명함 확인·저장소 호출 순서를 기록한다.
 * 활성 기수는 [cohorts] 로, 현재 기수 활동 회원 자격은 [profileCards] 로, 명함 등록 여부는 [cards] 로 바꿔 가며 시험한다.
 */
class CoffeeChatSettingTestFixture {
    val events = mutableListOf<String>()
    val cohorts = FakeActiveCohortQuery(events)
    val profileCards = FakeMemberProfileCardPort(events)
    val settings = FakeCoffeeChatSettingPersistencePort(events, profileCards::isCurrentCohortMember)
    val members = FakeMemberProfileLockPort(events)
    val cards = FakeBusinessCardExistencePort(events)
    val commandService = CoffeeChatSettingCommandService(settings, members, profileCards, cards, cohorts)
    val queryService = CoffeeChatSettingQueryService(settings, cohorts)

    /**
     * 회원 행을 만든다. [activeInCohort] 가 있으면 그 기수의 활동 회원 자격도 준다(기본은 지금 활성 기수).
     * 자격 없는 회원(승인 대기, 역할 미배정, 활동 정지·종료, 이전 기수만 소속)은 [activeInCohort] 를 null 로 준다.
     * 기본은 명함을 등록한 회원이다. 명함 없는 회원은 [card] 를 false 로 준다.
     */
    fun addMember(
        memberId: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: Instant? = null,
        activeInCohort: CohortId? = cohorts.activeCohortId,
        card: Boolean = true,
    ): MemberId {
        members.profiles[memberId] =
            MemberProfile(
                memberId = memberId,
                name = "회원$memberId",
                part = MemberPart.SERVER,
                status = status,
                deletedAt = deletedAt,
                completedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        if (activeInCohort != null) profileCards.grant(MemberId(memberId), activeInCohort)
        if (card) cards.register(MemberId(memberId))
        return MemberId(memberId)
    }

    /** 활성 기수를 바꾼다. 회원 자격은 따로 [FakeMemberProfileCardPort.grant] 로 준다. */
    fun switchActiveCohort(cohortId: CohortId?) {
        cohorts.activeCohortId = cohortId
    }

    /**
     * 활성 기수를 없애고 [latest] 를 번호가 가장 큰 기수로 남긴다.
     * 대체가 있는 활성 기수 조회는 이때 [latest] 를 돌려주므로, 그 조회를 쓰는 코드는 이전 기수의 설정을 읽고 쓰게 된다.
     */
    fun deactivateAllCohorts(latest: CohortId = requireNotNull(cohorts.activeCohortId)) {
        cohorts.latestCohortId = latest
        cohorts.activeCohortId = null
    }

    /** [cohortId] 기수(기본은 지금 활성 기수)에 저장된 설정. */
    fun stored(
        memberId: MemberId,
        cohortId: CohortId = requireNotNull(cohorts.activeCohortId),
    ): CoffeeChatSetting? = settings.stored(memberId, cohortId)

    /** 컨텍스트를 공유하는 테스트가 메서드마다 처음 상태로 되돌릴 때 쓴다. */
    fun reset() {
        settings.clear()
        members.profiles.clear()
        profileCards.clear()
        cards.clear()
        cohorts.activeCohortId = COHORT
        cohorts.latestCohortId = null
        events.clear()
    }

    companion object {
        val COHORT = CohortId(19L)
        val NEXT_COHORT = CohortId(20L)

        fun line(
            days: List<DayOfWeek?>?,
            start: String?,
            end: String?,
            memo: String? = null,
        ) = CoffeeChatAvailableTimeRequest(daysOfWeek = days, startTime = start, endTime = end, memo = memo)
    }
}

/**
 * 명함 등록과 공개 여부만 흉내 낸다. 커피챗 설정은 열기 요청에서 본인 명함이 있고 공개인지만 본다.
 * 조회할 때마다 [events] 에 "card:회원ID" 를 남겨, 회원 행 잠금 뒤에 확인하는지와 닫기·시간 저장에서는 묻지 않는지 볼 수 있게 한다.
 */
class FakeBusinessCardExistencePort(
    private val events: MutableList<String>,
) : BusinessCardPersistencePort {
    private val cards = linkedMapOf<Long, BusinessCard>()

    @Synchronized
    fun register(
        memberId: MemberId,
        isPublic: Boolean = true,
    ) {
        cards[memberId.value] =
            BusinessCard(
                memberId = memberId,
                affiliationType = BusinessCardAffiliationType.EMPLOYED,
                affiliationName = "디프만",
                introduction = "회원${memberId.value} 입니다",
                interests = listOf("커피"),
                isPublic = isPublic,
            )
    }

    @Synchronized
    fun clear() = cards.clear()

    @Synchronized
    override fun findByMemberId(memberId: MemberId): BusinessCard? {
        events += "card:${memberId.value}"
        return cards[memberId.value]
    }

    override fun save(card: BusinessCard): BusinessCard = throw UnsupportedOperationException()

    override fun changeVisibility(
        memberId: MemberId,
        isPublic: Boolean,
    ): BusinessCard? = throw UnsupportedOperationException()
}

/** 회원 행 잠금만 흉내 낸다. 커피챗 설정은 잠금 조회 외의 프로필 기능을 쓰지 않는다. */
class FakeMemberProfileLockPort(
    private val events: MutableList<String>,
) : MemberProfilePersistencePort {
    val profiles = mutableMapOf<Long, MemberProfile>()

    /** 회원 행 잠금을 얻은 직후에 부른다. 잠금을 기다리는 동안 다른 요청이 먼저 처리된 상황을 만들 때 쓴다. */
    var onLock: (Long) -> Unit = {}

    @Synchronized
    override fun lockProfile(memberId: Long): MemberProfile? {
        events += "lock:$memberId"
        onLock(memberId)
        return profiles[memberId]
    }

    @Synchronized
    override fun findProfile(memberId: Long): MemberProfile? = profiles[memberId]

    override fun completeProfile(
        memberId: Long,
        name: String,
        part: MemberPart,
    ): Boolean = throw UnsupportedOperationException()

    override fun resetCompletion(memberId: Long): Unit = throw UnsupportedOperationException()

    override fun hasAppleAccount(memberId: Long): Boolean = throw UnsupportedOperationException()
}

/**
 * 활성 기수 조회만 흉내 낸다. 실제 서비스처럼 두 조회의 차이를 그대로 둔다.
 * - [findActiveCohortId] 는 활성 기수가 없으면 null 이다.
 * - [getActiveCohortId] 는 활성 기수가 없으면 번호가 가장 큰 기수([latestCohortId])로 대체하고, 그것도 없으면 [CohortNotFoundException] 이다.
 * 커피챗은 대체 없는 조회만 써야 하므로, 어느 쪽을 불렀는지 [events] 에 "cohort"(대체 없음)와 "cohort-fallback"(대체 있음)으로 남긴다.
 */
class FakeActiveCohortQuery(
    private val events: MutableList<String>,
) : CohortQueryUseCase {
    var activeCohortId: CohortId? = CoffeeChatSettingTestFixture.COHORT

    /** 활성 기수가 없을 때 [getActiveCohortId] 가 대신 돌려주는 기수. 실제 서비스의 "번호가 가장 큰 기수"에 해당한다. */
    var latestCohortId: CohortId? = null

    @Synchronized
    override fun getActiveCohortId(): CohortId {
        events += "cohort-fallback"
        return activeCohortId ?: latestCohortId ?: throw CohortNotFoundException()
    }

    override fun getActiveCohortValue(): String = getActiveCohortId().value.toString()

    @Synchronized
    override fun findActiveCohortId(): CohortId? {
        events += "cohort"
        return activeCohortId
    }
}

/** 현재 기수 활동 회원 자격(디퍼 프로필 카드 조회 기준)을 (회원, 기수) 집합으로 흉내 낸다. */
class FakeMemberProfileCardPort(
    private val events: MutableList<String>,
) : MemberProfileCardPersistencePort {
    private val granted = mutableSetOf<Pair<Long, Long>>()

    @Synchronized
    fun grant(
        memberId: MemberId,
        cohortId: CohortId,
    ) {
        granted += memberId.value to cohortId.value
    }

    @Synchronized
    fun revoke(
        memberId: MemberId,
        cohortId: CohortId,
    ) {
        granted -= memberId.value to cohortId.value
    }

    @Synchronized
    fun clear() = granted.clear()

    @Synchronized
    fun isCurrentCohortMember(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean = (memberId.value to cohortId.value) in granted

    @Synchronized
    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? {
        events += "eligible:${memberId.value}"
        if (!isCurrentCohortMember(memberId, cohortId)) return null
        return MemberProfileCard(
            memberId = memberId.value,
            name = "회원${memberId.value}",
            teamNumber = null,
            part = null,
        )
    }
}
