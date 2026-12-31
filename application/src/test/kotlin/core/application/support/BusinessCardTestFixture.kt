package core.application.support

import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId

/**
 * 명함 서비스 조립. 명함·소셜뱃지·프로필 카드 포트는 Fake, 서비스는 실제 구현을 쓴다.
 * 프로필 카드 자격(현재 기수 활동 회원) 판정 SQL 은 MemberProfileCardMySqlIntegrationTest 가 검증하므로,
 * 여기서는 [deeper] 로 등록한 회원만 현재 기수 활동 회원으로 본다.
 * 저장 순서(회원 행 잠금 → 자격 확인 → 저장)는 [calls] 에 남는 호출 기록으로 확인한다.
 */
class BusinessCardTestFixture(
    activeCohort: Long = 19L,
) {
    /** 포트 호출 순서. "lock:1", "eligibility:1", "save:1" 처럼 남는다. */
    val calls = mutableListOf<String>()

    val cards = FakeBusinessCardPersistencePort { calls += "save:${it.value}" }
    val socialBadges = FakeSocialBadgePersistencePort()
    val members = FakeMemberProfilePersistencePort { calls += "lock:$it" }
    val profiles = FakeMemberProfileCardPersistencePort(activeCohort) { calls += "eligibility:${it.value}" }

    val cohorts = FakeActiveCohortQueryUseCase(activeCohort)

    val profileCardQueryService = MemberProfileCardQueryService(profiles, cohorts)

    val queryService = BusinessCardQueryService(cards, socialBadges, profileCardQueryService, profiles, cohorts)
    val settings = FakeCoffeeChatSettingPersistencePort(calls)
    val commandService = BusinessCardCommandService(cards, socialBadges, members, profileCardQueryService, settings)

    /** 현재 기수 활동 회원을 등록한다(회원 행 + 활동 자격). */
    fun deeper(
        memberId: Long,
        name: String = "디퍼$memberId",
        teamNumber: Int? = 3,
        part: MemberPart? = MemberPart.SERVER,
    ): MemberId {
        members.put(memberId, name, part)
        profiles.put(MemberProfileCard(memberId = memberId, name = name, teamNumber = teamNumber, part = part))
        return MemberId(memberId)
    }

    /** 회원 행은 있지만 현재 기수 활동 자격이 없는 회원(활동 정지·이전 기수만 소속 등)으로 만든다. */
    fun loseEligibility(memberId: MemberId) {
        profiles.remove(memberId.value)
    }

    /** 회원 행까지 없는 상태(영구 삭제)로 만든다. */
    fun purge(memberId: MemberId) {
        profiles.remove(memberId.value)
        members.remove(memberId.value)
    }
}

/** 회원 행 잠금만 흉내 낸다. 실제 행 잠금과 삭제·정지 경합은 MySQL 통합 테스트가 검증한다. */
class FakeMemberProfilePersistencePort(
    private val onLock: (Long) -> Unit = {},
) : MemberProfilePersistencePort {
    private val rows = linkedMapOf<Long, MemberProfile>()

    @Synchronized
    override fun findProfile(memberId: Long): MemberProfile? = rows[memberId]

    @Synchronized
    override fun lockProfile(memberId: Long): MemberProfile? {
        onLock(memberId)
        return rows[memberId]
    }

    override fun completeProfile(
        memberId: Long,
        name: String,
        part: MemberPart,
    ): Boolean = error("명함 테스트에서는 쓰지 않는다")

    override fun resetCompletion(memberId: Long) = error("명함 테스트에서는 쓰지 않는다")

    override fun hasAppleAccount(memberId: Long): Boolean = error("명함 테스트에서는 쓰지 않는다")

    @Synchronized
    fun put(
        memberId: Long,
        name: String,
        part: MemberPart?,
    ) {
        rows[memberId] = MemberProfile(memberId, name, part, MemberStatus.ACTIVE, deletedAt = null, completedAt = null)
    }

    @Synchronized
    fun remove(memberId: Long) {
        rows.remove(memberId)
    }
}

class FakeMemberProfileCardPersistencePort(
    private val activeCohort: Long,
    private val onFind: (MemberId) -> Unit = {},
) : MemberProfileCardPersistencePort {
    private val rows = linkedMapOf<Long, MemberProfileCard>()

    @Synchronized
    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? {
        require(cohortId.value == activeCohort) { "현재 기수 기준으로 조회해야 한다" }
        onFind(memberId)
        return rows[memberId.value]
    }

    @Synchronized
    fun put(profile: MemberProfileCard) {
        rows[profile.memberId] = profile
    }

    @Synchronized
    fun remove(memberId: Long) {
        rows.remove(memberId)
    }
}

class FakeActiveCohortQueryUseCase(
    private val active: Long,
) : CohortQueryUseCase {
    /** false 면 활성 기수가 없는 상태다. 그때 [getActiveCohortId] 는 실제 구현처럼 번호가 가장 큰 기수로 넘어간다. */
    @Volatile
    var hasActiveCohort: Boolean = true

    override fun getActiveCohortId(): CohortId = CohortId(active)

    override fun getActiveCohortValue(): String = active.toString()

    override fun findActiveCohortId(): CohortId? = CohortId(active).takeIf { hasActiveCohort }
}
