package core.application.coffeeChat.setting.application.service

import core.application.cohort.application.exception.CohortExceptionCode
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.support.CoffeeChatSettingTestFixture
import core.application.support.CoffeeChatSettingTestFixture.Companion.COHORT
import core.application.support.CoffeeChatSettingTestFixture.Companion.NEXT_COHORT
import core.application.support.CoffeeChatSettingTestFixture.Companion.line
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY

class CoffeeChatSettingQueryServiceTest {
    private val fixture = CoffeeChatSettingTestFixture()
    private val service = fixture.queryService
    private val memberId = fixture.addMember(1L)

    @Test
    fun `설정을 저장한 적이 없는 회원은 닫힘과 빈 가능한 시간으로 조회된다`() {
        val response = service.getMySetting(memberId)

        assertThat(response.isOpen).isFalse()
        assertThat(response.availableTimes).isEmpty()
        assertThat(service.isOpen(memberId)).isFalse()
        assertThat(service.getSetting(memberId).availableTimes).isEmpty()
        // 조회만으로 설정 행을 만들지 않는다.
        assertThat(fixture.stored(memberId)).isNull()
    }

    @Test
    fun `다른 기능은 회원의 열림 여부와 주간 가능한 시간 줄을 읽을 수 있다`() {
        fixture.commandService.replaceAvailableTimes(
            memberId,
            listOf(line(listOf(MONDAY, THURSDAY), "19:00", "21:00", "저녁만 가능")),
            isOpen = true,
        )

        assertThat(service.isOpen(memberId)).isTrue()
        val setting = service.getSetting(memberId)
        assertThat(setting.isOpen).isTrue()
        val time = setting.availableTimes.single()
        assertThat(time.daysOfWeek).containsExactly(MONDAY, THURSDAY)
        assertThat(time.startMinute).isEqualTo(19 * 60)
        assertThat(time.endMinute).isEqualTo(21 * 60)
        assertThat(time.memo).isEqualTo("저녁만 가능")
    }

    @Test
    fun `닫은 회원과 설정이 없는 회원은 열어 둔 회원 목록에서 빠진다`() {
        val closed = fixture.addMember(2L)
        val neverSaved = fixture.addMember(3L)
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        fixture.commandService.replaceAvailableTimes(closed, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        fixture.commandService.changeOpen(closed, false)

        assertThat(service.findOpenMemberIds(listOf(memberId, closed, neverSaved))).containsExactly(memberId)
        assertThat(service.findOpenMemberIds(emptyList())).isEmpty()
        assertThat(service.isOpen(closed)).isFalse()
        // 닫아도 등록한 가능한 시간은 남아 있어 다시 열 수 있다.
        assertThat(service.getSetting(closed).availableTimes).hasSize(1)
        assertThat(service.isOpen(MemberId(99L))).isFalse()
    }

    @Test
    fun `현재 기수 활동 회원이 아니면 본인 설정 조회는 MEMBER-404-04 다`() {
        val pending = fixture.addMember(5L, status = MemberStatus.PENDING, activeInCohort = null)
        val previousCohortOnly = fixture.addMember(6L, activeInCohort = CohortId(18L))

        listOf(pending, previousCohortOnly, MemberId(99L)).forEach { member ->
            assertThatThrownBy { service.getMySetting(member) }
                .isInstanceOfSatisfying(BusinessException::class.java) {
                    assertThat(it.getCode()).isEqualTo(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
                }
        }
        assertThat(fixture.events.filter { it.startsWith("find") }).isEmpty()
    }

    @Test
    fun `본인 설정 조회와 조회 포트는 자격과 설정 가능한 시간을 저장소 조회 한 번으로 함께 읽는다`() {
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        // 자격 확인과 설정·가능한 시간 읽기를 나눠 부르면 그 사이에 커밋된 변경이 섞일 수 있다.
        fixture.events.clear()
        assertThat(service.getMySetting(memberId).availableTimes).hasSize(1)
        assertThat(fixture.events).containsExactly("cohort", "read:1")

        fixture.events.clear()
        assertThat(service.getSetting(memberId).availableTimes).hasSize(1)
        assertThat(fixture.events).containsExactly("cohort", "read:1")
    }

    @Test
    fun `열어 둔 회원이 자격을 잃으면 닫힌 것으로 보고 열어 둔 회원 목록에서도 빠진다`() {
        val stillActive = fixture.addMember(2L)
        listOf(memberId, stillActive).forEach {
            fixture.commandService.replaceAvailableTimes(it, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        }
        // 정지·종료·탈퇴·역할 회수처럼 현재 기수 자격만 사라지고 설정 행은 열린 채 남아 있는 상태.
        fixture.profileCards.revoke(memberId, COHORT)

        assertThat(fixture.stored(memberId)!!.isOpen).isTrue()
        assertThat(service.isOpen(memberId)).isFalse()
        assertThat(service.findOpenMemberIds(listOf(memberId, stillActive))).containsExactly(stillActive)
        val setting = service.getSetting(memberId)
        assertThat(setting.isOpen).isFalse()
        assertThat(setting.availableTimes).isEmpty()
    }

    @Test
    fun `조회는 활성 기수의 설정만 보므로 기수가 바뀌면 이전 기수에서 열어 둔 회원도 닫힘으로 보인다`() {
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        assertThat(service.isOpen(memberId)).isTrue()

        fixture.switchActiveCohort(NEXT_COHORT)
        fixture.profileCards.grant(memberId, NEXT_COHORT)

        assertThat(service.isOpen(memberId)).isFalse()
        assertThat(service.findOpenMemberIds(listOf(memberId))).isEmpty()
        assertThat(service.getSetting(memberId).availableTimes).isEmpty()
        assertThat(service.getSetting(memberId).cohortId).isEqualTo(NEXT_COHORT)
        // 이전 기수 기록은 남아 있다.
        assertThat(fixture.stored(memberId, COHORT)!!.isOpen).isTrue()
    }

    @Test
    fun `활성 기수가 없으면 이전 기수에 열어 둔 설정이 남아 있어도 설정 조회는 COHORT-404-1 이고 열림 판정은 닫힘이다`() {
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        // 기수 행은 남아 있고 활성 기수만 없는 기간. 대체가 있는 조회는 번호가 가장 큰 기수(COHORT)를 돌려준다.
        fixture.deactivateAllCohorts(latest = COHORT)
        fixture.events.clear()

        listOf<() -> Any>({ service.getMySetting(memberId) }, { service.getSetting(memberId) }).forEach { read ->
            assertThatThrownBy { read() }
                .isInstanceOfSatisfying(CohortNotFoundException::class.java) {
                    assertThat(it.getCode()).isEqualTo(CohortExceptionCode.COHORT_NOT_FOUND)
                }
        }
        // 판정용 조회는 예외를 던지지 않는다.
        assertThat(service.isOpen(memberId)).isFalse()
        assertThat(service.findOpenMemberIds(listOf(memberId))).isEmpty()

        // 대체가 있는 조회를 한 번도 쓰지 않았고 저장소도 읽지 않았다.
        assertThat(fixture.events).containsExactly("cohort", "cohort", "cohort", "cohort")
        assertThat(fixture.stored(memberId, COHORT)!!.isOpen).isTrue()
    }

    @Test
    fun `기수를 받는 조회는 활성 기수를 다시 읽지 않고 넘겨받은 기수의 설정만 본다`() {
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        fixture.events.clear()

        assertThat(service.isOpen(memberId, COHORT)).isTrue()
        val setting = service.getSetting(memberId, COHORT)
        assertThat(setting.isOpen).isTrue()
        assertThat(setting.availableTimes).hasSize(1)
        assertThat(fixture.events).containsExactly("read:1")

        // 다른 기수로 물으면 그 기수 기준이다. 자격도 설정도 없으니 닫힘·빈 목록이다.
        assertThat(service.isOpen(memberId, NEXT_COHORT)).isFalse()
        val other = service.getSetting(memberId, NEXT_COHORT)
        assertThat(other.cohortId).isEqualTo(NEXT_COHORT)
        assertThat(other.isOpen).isFalse()
        assertThat(other.availableTimes).isEmpty()
    }

    @Test
    fun `기수를 받지 않는 조회는 활성 기수를 대체 없이 한 번 읽어 같은 결과를 낸다`() {
        fixture.commandService.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        fixture.events.clear()

        assertThat(service.isOpen(memberId)).isEqualTo(service.isOpen(memberId, COHORT))
        val setting = service.getSetting(memberId)
        assertThat(setting.cohortId).isEqualTo(COHORT)
        assertThat(setting.isOpen).isTrue()
        assertThat(setting.availableTimes).isEqualTo(service.getSetting(memberId, COHORT).availableTimes)
        assertThat(service.findOpenMemberIds(listOf(memberId))).containsExactly(memberId)
        assertThat(fixture.events.filter { it.startsWith("cohort") }).containsExactly("cohort", "cohort", "cohort")
    }
}
