package core.application.support

import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId

/**
 * 명함 서비스 조립. 명함·소셜뱃지·프로필 카드 포트는 Fake, 서비스는 실제 구현을 쓴다.
 * 프로필 카드 자격(현재 기수 활동 회원) 판정 SQL 은 MemberProfileCardMySqlIntegrationTest 가 검증하므로,
 * 여기서는 [deeper] 로 등록한 회원만 현재 기수 활동 회원으로 본다.
 */
class BusinessCardTestFixture(
    activeCohort: Long = 19L,
) {
    val cards = FakeBusinessCardPersistencePort()
    val socialBadges = FakeSocialBadgePersistencePort()
    val profiles = FakeMemberProfileCardPersistencePort(activeCohort)

    private val profileCardQueryService =
        MemberProfileCardQueryService(profiles, FakeActiveCohortQueryUseCase(activeCohort))

    val queryService = BusinessCardQueryService(cards, socialBadges, profileCardQueryService)
    val commandService = BusinessCardCommandService(cards, socialBadges, profileCardQueryService)

    /** 현재 기수 활동 회원을 등록한다. */
    fun deeper(
        memberId: Long,
        name: String = "디퍼$memberId",
        teamNumber: Int? = 3,
        part: MemberPart? = MemberPart.SERVER,
    ): MemberId {
        profiles.put(MemberProfileCard(memberId = memberId, name = name, teamNumber = teamNumber, part = part))
        return MemberId(memberId)
    }
}

class FakeMemberProfileCardPersistencePort(
    private val activeCohort: Long,
) : MemberProfileCardPersistencePort {
    private val rows = linkedMapOf<Long, MemberProfileCard>()

    @Synchronized
    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? {
        require(cohortId.value == activeCohort) { "현재 기수 기준으로 조회해야 한다" }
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
    override fun getActiveCohortId(): CohortId = CohortId(active)

    override fun getActiveCohortValue(): String = active.toString()

    override fun findActiveCohortId(): CohortId = CohortId(active)
}
