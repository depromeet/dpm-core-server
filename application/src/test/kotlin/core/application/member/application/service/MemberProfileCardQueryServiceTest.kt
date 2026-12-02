package core.application.member.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class MemberProfileCardQueryServiceTest {
    private val cohort = 19L

    private fun service(profile: MemberProfileCard?) =
        MemberProfileCardQueryService(
            memberProfileCardPersistencePort = FakeProfileCardPort(profile, cohort),
            cohortQueryUseCase = FakeCohortQueryUseCase(cohort),
        )

    @Test
    fun `대상 회원이면 프로필과 현재 기수 번호를 내려준다`() {
        val response =
            service(MemberProfileCard(memberId = 2, name = "가람", teamNumber = 3, part = MemberPart.SERVER))
                .getProfile(MemberId(2))

        assertThat(response.memberId).isEqualTo(2)
        assertThat(response.name).isEqualTo("가람")
        assertThat(response.cohort).isEqualTo("19")
        assertThat(response.teamNumber).isEqualTo(3)
        assertThat(response.part).isEqualTo(MemberPart.SERVER)
    }

    @Test
    fun `팀 번호와 파트가 없으면 null 로 내려준다`() {
        val response =
            service(MemberProfileCard(memberId = 2, name = "가람", teamNumber = null, part = null))
                .getProfile(MemberId(2))

        assertThat(response.teamNumber).isNull()
        assertThat(response.part).isNull()
    }

    @Test
    fun `대상이 아니면(포트 null) MEMBER-404-04 다`() {
        assertThatThrownBy { service(profile = null).getProfile(MemberId(2)) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.code)
            }
    }

    private class FakeProfileCardPort(
        private val profile: MemberProfileCard?,
        private val cohort: Long,
    ) : MemberProfileCardPersistencePort {
        override fun findCurrentCohortProfile(
            memberId: MemberId,
            cohortId: CohortId,
        ): MemberProfileCard? {
            require(cohortId.value == cohort) { "현재 기수 기준으로 조회해야 한다" }
            return profile
        }
    }

    private class FakeCohortQueryUseCase(
        private val active: Long,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = CohortId(active)

        override fun getActiveCohortValue(): String = active.toString()

        override fun findActiveCohortId(): CohortId = CohortId(active)
    }
}
