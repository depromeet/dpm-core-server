package core.application.coffeeChat.setting.application.service

import core.application.support.CoffeeChatSettingTestFixture
import core.application.support.CoffeeChatSettingTestFixture.Companion.line
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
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
        assertThat(fixture.settings.stored(memberId)).isNull()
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
}
