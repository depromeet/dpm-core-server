package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberDeletedException
import core.application.member.application.exception.MemberNotFoundException
import core.application.support.CoffeeChatSettingTestFixture
import core.application.support.CoffeeChatSettingTestFixture.Companion.line
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Instant

class CoffeeChatSettingCommandServiceTest {
    private val fixture = CoffeeChatSettingTestFixture()
    private val service = fixture.commandService
    private val memberId = fixture.addMember(1L)

    @Test
    fun `가능한 시간이 한 줄도 없으면 열 수 없고 아무것도 저장하지 않는다`() {
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) { service.changeOpen(memberId, true) }

        assertThat(fixture.settings.stored(memberId)).isNull()
    }

    @Test
    fun `첫 가능한 시간 등록과 열기를 한 요청으로 함께 저장한다`() {
        val result = service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        assertThat(result.isOpen).isTrue()
        assertThat(result.autoClosed).isFalse()
        val stored = fixture.settings.stored(memberId)!!
        assertThat(stored.isOpen).isTrue()
        assertThat(stored.availableTimes).hasSize(1)
    }

    @Test
    fun `열기 값을 보내지 않으면 가능한 시간만 바꾸고 열림 여부는 그대로 둔다`() {
        val closed = service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        assertThat(closed.isOpen).isFalse()

        service.changeOpen(memberId, true)
        val stillOpen = service.replaceAvailableTimes(memberId, listOf(line(listOf(TUESDAY), "10:00", "11:00")), isOpen = null)

        assertThat(stillOpen.isOpen).isTrue()
        assertThat(stillOpen.availableTimes.single().daysOfWeek).containsExactly(TUESDAY)
    }

    @Test
    fun `가능한 시간을 등록한 뒤에는 열고 닫을 수 있고 닫아도 가능한 시간은 남는다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)

        assertThat(service.changeOpen(memberId, true).isOpen).isTrue()
        val closed = service.changeOpen(memberId, false)

        assertThat(closed.isOpen).isFalse()
        assertThat(closed.availableTimes).hasSize(1)
        assertThat(fixture.settings.stored(memberId)!!.availableTimes).hasSize(1)
    }

    @Test
    fun `열려 있을 때 마지막 가능한 시간을 지우면 함께 닫히고 응답에 드러난다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        val result = service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        assertThat(result.isOpen).isFalse()
        assertThat(result.autoClosed).isTrue()
        assertThat(result.availableTimes).isEmpty()
        val stored = fixture.settings.stored(memberId)!!
        assertThat(stored.isOpen).isFalse()
        assertThat(stored.availableTimes).isEmpty()
    }

    @Test
    fun `여러 줄 중 일부만 지우면 열림을 유지한다`() {
        service.replaceAvailableTimes(
            memberId,
            listOf(line(listOf(MONDAY), "19:00", "21:00"), line(listOf(TUESDAY), "19:00", "21:00")),
            isOpen = true,
        )

        val result = service.replaceAvailableTimes(memberId, listOf(line(listOf(TUESDAY), "19:00", "21:00")), isOpen = null)

        assertThat(result.isOpen).isTrue()
        assertThat(result.autoClosed).isFalse()
    }

    @Test
    fun `닫혀 있을 때 가능한 시간을 전부 지우면 자동으로 닫힌 것으로 표시하지 않는다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)

        val result = service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        assertThat(result.isOpen).isFalse()
        assertThat(result.autoClosed).isFalse()
    }

    @Test
    fun `가능한 시간을 전부 지우면서 닫기를 함께 요청하면 요청대로 닫힌 것이다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        val result = service.replaceAvailableTimes(memberId, emptyList(), isOpen = false)

        assertThat(result.isOpen).isFalse()
        assertThat(result.autoClosed).isFalse()
    }

    @Test
    fun `가능한 시간을 전부 지우면서 열기를 함께 요청하면 거부하고 기존 설정을 그대로 둔다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) {
            service.replaceAvailableTimes(memberId, emptyList(), isOpen = true)
        }

        val stored = fixture.settings.stored(memberId)!!
        assertThat(stored.isOpen).isTrue()
        assertThat(stored.availableTimes).hasSize(1)
    }

    @Test
    fun `가능한 시간을 저장하면서 닫기를 함께 요청할 수 있다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        val result = service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = false)

        assertThat(result.isOpen).isFalse()
        assertThat(result.autoClosed).isFalse()
        assertThat(result.availableTimes).hasSize(1)
    }

    @Test
    fun `한 줄의 요일 여러 개와 시각 메모를 저장한 순서 그대로 돌려준다`() {
        val result =
            service.replaceAvailableTimes(
                memberId,
                listOf(
                    line(listOf(SATURDAY, MONDAY, WEDNESDAY), "19:00", "21:30", "강남역 근처면 좋아요"),
                    line(listOf(SUNDAY), "00:00", "23:30"),
                    line(listOf(MONDAY), "09:00", "10:00", "   "),
                ),
                isOpen = null,
            )

        assertThat(result.availableTimes.map { it.daysOfWeek })
            .containsExactly(listOf(MONDAY, WEDNESDAY, SATURDAY), listOf(SUNDAY), listOf(MONDAY))
        assertThat(result.availableTimes.map { it.startTime to it.endTime })
            .containsExactly("19:00" to "21:30", "00:00" to "23:30", "09:00" to "10:00")
        assertThat(result.availableTimes.map { it.memo }).containsExactly("강남역 근처면 좋아요", null, null)
        assertThat(fixture.queryService.getMySetting(memberId).availableTimes).isEqualTo(result.availableTimes)
    }

    @Test
    fun `30분 단위가 아닌 시각은 거부한다`() {
        listOf("19:15" to "21:00", "19:00" to "21:45", "19:01" to "20:00").forEach { (start, end) ->
            assertCode(CoffeeChatSettingExceptionCode.NOT_HALF_HOUR_UNIT) { replace(line(listOf(MONDAY), start, end)) }
        }
    }

    @Test
    fun `HH mm 형식이 아니거나 하루를 벗어난 시각은 거부한다`() {
        listOf("9:00", "24:00", "19:60", "19-00", "", "19:00:00", " 19:00").forEach { text ->
            assertCode(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT) { replace(line(listOf(MONDAY), text, "23:30")) }
            assertCode(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT) { replace(line(listOf(MONDAY), "00:00", text)) }
        }
    }

    @Test
    fun `끝 시각이 시작 시각과 같거나 이르면 거부한다`() {
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "21:00", "19:00")) }
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "19:00", "19:00")) }
        // 자정을 넘는 구간은 같은 날 안의 구간이 아니라 역전으로 본다.
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "22:00", "02:00")) }
    }

    @Test
    fun `요일이 비었거나 한 줄에 같은 요일이 두 번 있으면 거부한다`() {
        assertCode(CoffeeChatSettingExceptionCode.EMPTY_DAYS) { replace(line(emptyList(), "19:00", "21:00")) }
        assertCode(CoffeeChatSettingExceptionCode.DUPLICATED_DAY) { replace(line(listOf(MONDAY, MONDAY), "19:00", "21:00")) }
    }

    @Test
    fun `같은 요일에서 시간이 겹치거나 똑같은 줄이 있으면 거부한다`() {
        // 일부 겹침: 수요일이 두 줄에 모두 있다.
        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            replace(line(listOf(MONDAY, WEDNESDAY), "10:00", "12:00"), line(listOf(WEDNESDAY, FRIDAY), "11:30", "13:00"))
        }
        // 완전히 같은 줄
        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            replace(line(listOf(MONDAY), "10:00", "12:00"), line(listOf(MONDAY), "10:00", "12:00"))
        }
        // 한 줄이 다른 줄을 품는 경우. 사이에 겹치지 않는 줄이 끼어 있어도 찾아낸다.
        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            replace(
                line(listOf(THURSDAY), "13:00", "13:30"),
                line(listOf(THURSDAY), "09:00", "18:00"),
                line(listOf(TUESDAY), "09:00", "18:00"),
            )
        }
    }

    @Test
    fun `끝과 시작이 맞닿은 구간과 요일이 다른 같은 시간대는 겹치지 않는다`() {
        val result =
            replace(
                line(listOf(MONDAY), "12:00", "14:00"),
                line(listOf(MONDAY), "10:00", "12:00"),
                line(listOf(MONDAY), "14:00", "14:30"),
                line(listOf(TUESDAY, WEDNESDAY), "10:00", "12:00"),
            )

        assertThat(result.availableTimes).hasSize(4)
    }

    @Test
    fun `메모는 255자까지 저장하고 넘으면 거부한다`() {
        val result = replace(line(listOf(MONDAY), "19:00", "21:00", "가".repeat(255)))
        assertThat(result.availableTimes.single().memo).hasSize(255)

        assertCode(CoffeeChatSettingExceptionCode.MEMO_TOO_LONG) { replace(line(listOf(MONDAY), "19:00", "21:00", "가".repeat(256))) }
    }

    @Test
    fun `겹치지 않게 만들 수 있는 최대 줄 수까지 저장하고 넘으면 겹침 검사 전에 거부한다`() {
        val everySlot =
            listOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY).flatMap { day ->
                (0 until 47).map { slot -> line(listOf(day), clock(slot * 30), clock(slot * 30 + 30)) }
            }
        // 같은 날 안의 구간만 받으므로 실제로 채울 수 있는 칸은 하루 47개(23:30 종료까지)다.
        assertThat(service.replaceAvailableTimes(memberId, everySlot, isOpen = null).availableTimes).hasSize(7 * 47)

        val tooMany = List(CoffeeChatSetting.MAX_AVAILABLE_TIMES + 1) { line(listOf(MONDAY), "19:00", "21:00") }
        assertCode(CoffeeChatSettingExceptionCode.TOO_MANY_AVAILABLE_TIMES) {
            service.replaceAvailableTimes(memberId, tooMany, isOpen = null)
        }
    }

    @Test
    fun `줄이나 요일 시각이 null 이면 입력 오류로 거부한다`() {
        listOf<List<CoffeeChatAvailableTimeRequest?>>(
            listOf(null),
            listOf(line(null, "19:00", "21:00")),
            listOf(line(listOf(MONDAY, null), "19:00", "21:00")),
            listOf(line(listOf(MONDAY), null, "21:00")),
            listOf(line(listOf(MONDAY), "19:00", null)),
        ).forEach { items ->
            assertCode(GlobalExceptionCode.INVALID_INPUT) { service.replaceAvailableTimes(memberId, items, isOpen = null) }
        }
    }

    @Test
    fun `입력이 잘못되면 기존 설정을 바꾸지 않는다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        val before = fixture.settings.stored(memberId)

        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            service.replaceAvailableTimes(
                memberId,
                listOf(line(listOf(FRIDAY), "10:00", "12:00"), line(listOf(FRIDAY), "11:00", "13:00")),
                isOpen = false,
            )
        }

        assertThat(fixture.settings.stored(memberId)).isSameAs(before)
    }

    @Test
    fun `본인 설정만 바뀌고 다른 회원의 설정은 그대로다`() {
        val other = fixture.addMember(2L)
        service.replaceAvailableTimes(other, listOf(line(listOf(FRIDAY), "10:00", "12:00")), isOpen = true)

        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        val untouched = fixture.settings.stored(other)!!
        assertThat(untouched.isOpen).isTrue()
        assertThat(untouched.availableTimes.single().daysOfWeek).containsExactly(FRIDAY)
        assertThat(fixture.events.filter { it.startsWith("save") }.map { it.substringAfter(":") })
            .containsExactly("2", "1", "1")
    }

    @Test
    fun `설정을 바꾸는 모든 경로는 회원 행을 먼저 잠근 뒤에 설정을 읽는다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        service.changeOpen(memberId, true)
        service.changeOpen(memberId, false)
        service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        assertThat(fixture.events).containsExactly(
            "lock:1", "find:1", "save:1",
            "lock:1", "find:1", "saveOpen:1",
            "lock:1", "find:1", "saveOpen:1",
            "lock:1", "find:1", "save:1",
        )
    }

    @Test
    fun `없는 회원이나 탈퇴 삭제된 회원은 설정을 바꿀 수 없다`() {
        assertThatThrownBy { service.changeOpen(MemberId(99L), false) }.isInstanceOf(MemberNotFoundException::class.java)
        val withdrawn = fixture.addMember(3L, status = MemberStatus.WITHDRAWN)
        val deleted = fixture.addMember(4L, deletedAt = Instant.parse("2026-12-01T00:00:00Z"))

        listOf(withdrawn, deleted).forEach { member ->
            assertThatThrownBy { service.replaceAvailableTimes(member, listOf(line(listOf(MONDAY), "19:00", "21:00")), true) }
                .isInstanceOf(MemberDeletedException::class.java)
            assertThat(fixture.settings.stored(member)).isNull()
        }
    }

    private fun replace(vararg lines: CoffeeChatAvailableTimeRequest) = service.replaceAvailableTimes(memberId, lines.toList(), isOpen = null)

    private fun clock(minuteOfDay: Int): String = CoffeeChatClockTime.format(minuteOfDay)

    private fun assertCode(
        expected: ExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(expected) }
    }
}
