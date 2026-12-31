package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.cohort.application.exception.CohortExceptionCode
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.support.CoffeeChatSettingTestFixture
import core.application.support.CoffeeChatSettingTestFixture.Companion.COHORT
import core.application.support.CoffeeChatSettingTestFixture.Companion.NEXT_COHORT
import core.application.support.CoffeeChatSettingTestFixture.Companion.line
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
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

        assertThat(fixture.stored(memberId)).isNull()
    }

    @Test
    fun `첫 가능한 시간 등록과 열기를 한 요청으로 함께 저장한다`() {
        val result = service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        assertThat(result.isOpen).isTrue()
        assertThat(result.autoClosed).isFalse()
        val stored = fixture.stored(memberId)!!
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
        assertThat(fixture.stored(memberId)!!.availableTimes).hasSize(1)
    }

    @Test
    fun `열려 있을 때 마지막 가능한 시간을 지우면 함께 닫히고 응답에 드러난다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)

        val result = service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        assertThat(result.isOpen).isFalse()
        assertThat(result.autoClosed).isTrue()
        assertThat(result.availableTimes).isEmpty()
        val stored = fixture.stored(memberId)!!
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

        val stored = fixture.stored(memberId)!!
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
        listOf("9:00", "24:30", "24:01", "25:00", "19:60", "19-00", "", "19:00:00", " 19:00", "24:00 ").forEach { text ->
            assertCode(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT) { replace(line(listOf(MONDAY), text, "23:30")) }
            assertCode(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT) { replace(line(listOf(MONDAY), "00:00", text)) }
        }
    }

    @Test
    fun `끝 시각에 한해 24시를 받아 하루의 마지막 30분까지 등록할 수 있다`() {
        val result =
            replace(
                line(listOf(MONDAY), "23:30", "24:00"),
                line(listOf(TUESDAY), "00:00", "24:00"),
            )

        assertThat(result.availableTimes.map { it.startTime to it.endTime })
            .containsExactly("23:30" to "24:00", "00:00" to "24:00")
        assertThat(fixture.stored(memberId)!!.availableTimes.map { it.endMinute }).containsExactly(1440, 1440)
        assertThat(fixture.queryService.getMySetting(memberId).availableTimes.map { it.endTime }).containsExactly("24:00", "24:00")
    }

    @Test
    fun `24시에 시작하는 줄은 끝 시각과 무관하게 거부한다`() {
        listOf("24:00", "00:30", "23:30").forEach { end ->
            assertCode(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT) { replace(line(listOf(MONDAY), "24:00", end)) }
        }
        assertThat(fixture.stored(memberId)).isNull()
    }

    @Test
    fun `24시에 끝나는 줄도 같은 요일의 다른 줄과 겹치면 거부하고 맞닿기만 하면 받는다`() {
        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            replace(line(listOf(MONDAY), "22:00", "24:00"), line(listOf(MONDAY), "23:30", "24:00"))
        }

        // 월요일 24:00 과 화요일 00:00 은 서로 다른 요일의 줄이라 겹침 검사 대상이 아니다.
        val result =
            replace(
                line(listOf(MONDAY), "22:00", "23:30"),
                line(listOf(MONDAY), "23:30", "24:00"),
                line(listOf(TUESDAY), "00:00", "01:00"),
            )
        assertThat(result.availableTimes).hasSize(3)
    }

    @Test
    fun `끝 시각이 시작 시각과 같거나 이르면 거부한다`() {
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "21:00", "19:00")) }
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "19:00", "19:00")) }
        // 자정을 넘는 구간은 같은 날 안의 구간이 아니라 역전으로 본다.
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "22:00", "02:00")) }
        assertCode(CoffeeChatSettingExceptionCode.REVERSED_TIME) { replace(line(listOf(MONDAY), "23:30", "00:00")) }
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
    fun `메모 길이는 글자 수로 세어 이모지도 한 글자로 본다`() {
        // 이모지 하나는 UTF-16 두 칸이지만 컬럼(VARCHAR(255))과 같은 기준인 코드포인트로는 한 글자다.
        val emoji = "\uD83D\uDE00"
        val full = emoji.repeat(255)
        assertThat(full.length).isEqualTo(510)

        val result = replace(line(listOf(MONDAY), "19:00", "21:00", full))
        assertThat(result.availableTimes.single().memo).isEqualTo(full)

        assertCode(CoffeeChatSettingExceptionCode.MEMO_TOO_LONG) { replace(line(listOf(MONDAY), "19:00", "21:00", emoji.repeat(256))) }
        assertCode(CoffeeChatSettingExceptionCode.MEMO_TOO_LONG) {
            replace(line(listOf(MONDAY), "19:00", "21:00", "가".repeat(254) + emoji + "나"))
        }
    }

    @Test
    fun `겹치지 않게 만들 수 있는 최대 줄 수까지 저장하고 넘으면 겹침 검사 전에 거부한다`() {
        val everySlot =
            listOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY).flatMap { day ->
                (0 until 48).map { slot -> line(listOf(day), clock(slot * 30), clock(slot * 30 + 30)) }
            }
        // 하루 48칸(마지막 칸은 23:30 ~ 24:00)을 7개 요일에 모두 채우면 정확히 최대 줄 수다.
        assertThat(everySlot).hasSize(CoffeeChatSetting.MAX_AVAILABLE_TIMES)
        assertThat(service.replaceAvailableTimes(memberId, everySlot, isOpen = null).availableTimes).hasSize(7 * 48)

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
        val before = fixture.stored(memberId)

        assertCode(CoffeeChatSettingExceptionCode.OVERLAPPED_TIME) {
            service.replaceAvailableTimes(
                memberId,
                listOf(line(listOf(FRIDAY), "10:00", "12:00"), line(listOf(FRIDAY), "11:00", "13:00")),
                isOpen = false,
            )
        }

        assertThat(fixture.stored(memberId)).isSameAs(before)
    }

    @Test
    fun `본인 설정만 바뀌고 다른 회원의 설정은 그대로다`() {
        val other = fixture.addMember(2L)
        service.replaceAvailableTimes(other, listOf(line(listOf(FRIDAY), "10:00", "12:00")), isOpen = true)

        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)

        val untouched = fixture.stored(other)!!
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
            "lock:1", "cohort", "eligible:1", "find:1", "save:1",
            // 열기 요청만 명함을 확인한다. 회원 행 잠금과 설정 조회 뒤, 저장 앞이다.
            "lock:1", "cohort", "eligible:1", "find:1", "card:1", "saveOpen:1",
            "lock:1", "cohort", "eligible:1", "find:1", "saveOpen:1",
            "lock:1", "cohort", "eligible:1", "find:1", "save:1",
        )
    }

    @Test
    fun `없는 회원이나 탈퇴 삭제된 회원은 설정을 바꿀 수 없고 자격을 묻기 전에 끝난다`() {
        // 잠금 결과가 없는 회원(이미 영구 삭제)은 설정 행을 만들려 하지 않는다.
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { service.changeOpen(MemberId(99L), false) }
        val withdrawn = fixture.addMember(3L, status = MemberStatus.WITHDRAWN)
        val deleted = fixture.addMember(4L, deletedAt = Instant.parse("2026-12-01T00:00:00Z"))

        listOf(withdrawn, deleted).forEach { member ->
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) {
                service.replaceAvailableTimes(member, listOf(line(listOf(MONDAY), "19:00", "21:00")), true)
            }
            assertThat(fixture.stored(member)).isNull()
        }
        assertThat(fixture.events).containsExactly("lock:99", "lock:3", "lock:4")
    }

    @Test
    fun `현재 기수 활동 회원이 아니면 설정을 바꿀 수 없고 저장소를 건드리지 않는다`() {
        // 승인 대기, 역할 미배정, 활동 정지·종료, 이전 기수만 소속인 회원은 모두 현재 기수 자격이 없다.
        val pending = fixture.addMember(5L, status = MemberStatus.PENDING, activeInCohort = null)
        val noRole = fixture.addMember(6L, activeInCohort = null)
        val previousCohortOnly = fixture.addMember(7L, activeInCohort = CohortId(18L))

        listOf(pending, noRole, previousCohortOnly).forEach { member ->
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { service.changeOpen(member, false) }
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) {
                service.replaceAvailableTimes(member, listOf(line(listOf(MONDAY), "19:00", "21:00")), true)
            }
            assertThat(fixture.stored(member)).isNull()
        }
        assertThat(fixture.events.filter { it.startsWith("find") || it.startsWith("save") }).isEmpty()
    }

    @Test
    fun `자격은 회원 행을 잠근 뒤에 다시 확인하므로 그 사이 자격을 잃은 요청은 저장되지 않는다`() {
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = true)
        fixture.profileCards.revoke(memberId, COHORT)
        fixture.events.clear()

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { service.changeOpen(memberId, false) }

        assertThat(fixture.events).containsExactly("lock:1", "cohort", "eligible:1")
        assertThat(fixture.stored(memberId)!!.isOpen).isTrue()
    }

    @Test
    fun `새 기수에서는 이전 기수의 열림과 가능한 시간이 넘어오지 않고 이전 기록은 그대로 남는다`() {
        service.replaceAvailableTimes(
            memberId,
            listOf(line(listOf(MONDAY), "19:00", "21:00"), line(listOf(TUESDAY), "19:00", "21:00")),
            isOpen = true,
        )
        fixture.switchActiveCohort(NEXT_COHORT)
        fixture.profileCards.grant(memberId, NEXT_COHORT)

        // 새 기수의 기본값은 닫힘·빈 목록이고, 가능한 시간이 없으니 바로 열 수도 없다.
        val fresh = fixture.queryService.getMySetting(memberId)
        assertThat(fresh.isOpen).isFalse()
        assertThat(fresh.availableTimes).isEmpty()
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) { service.changeOpen(memberId, true) }

        val saved = service.replaceAvailableTimes(memberId, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = null)
        assertThat(saved.isOpen).isFalse()
        assertThat(fixture.stored(memberId, NEXT_COHORT)!!.availableTimes.single().daysOfWeek).containsExactly(FRIDAY)

        // 이전 기수 행은 열림·줄 모두 그대로다.
        val previous = fixture.stored(memberId, COHORT)!!
        assertThat(previous.isOpen).isTrue()
        assertThat(previous.availableTimes.map { it.daysOfWeek.single() }).containsExactly(MONDAY, TUESDAY)

        // 새 기수의 줄을 전부 지워도 이전 기수 행은 닫히지 않는다.
        service.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
        assertThat(fixture.stored(memberId, COHORT)!!.isOpen).isTrue()
        assertThat(fixture.stored(memberId, COHORT)!!.availableTimes).hasSize(2)
    }

    @Test
    fun `활성 기수가 없으면 이전 기수에 활동 행이 남은 회원도 설정을 바꿀 수 없고 아무것도 저장하지 않는다`() {
        // 기수 행은 남아 있고 활성 기수만 없는 기간. 대체가 있는 조회는 번호가 가장 큰 기수(COHORT)를 돌려준다.
        service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = false)
        val neverSaved = fixture.addMember(2L)
        fixture.deactivateAllCohorts(latest = COHORT)
        fixture.events.clear()

        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) { service.changeOpen(memberId, true) }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) {
            service.replaceAvailableTimes(memberId, listOf(line(listOf(FRIDAY), "10:00", "11:00")), true)
        }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) {
            service.replaceAvailableTimes(neverSaved, listOf(line(listOf(MONDAY), "19:00", "21:00")), true)
        }

        // 회원 행을 잠근 뒤 대체 없는 활성 기수 조회에서 끝난다. 자격 확인과 저장소에는 닿지 않는다.
        assertThat(fixture.events).containsExactly("lock:1", "cohort", "lock:1", "cohort", "lock:2", "cohort")
        val untouched = fixture.stored(memberId, COHORT)!!
        assertThat(untouched.isOpen).isFalse()
        assertThat(untouched.availableTimes.single().daysOfWeek).containsExactly(MONDAY)
        assertThat(fixture.stored(neverSaved, COHORT)).isNull()
    }

    @Test
    fun `기수 행이 하나도 없어도 같은 COHORT-404-1 로 끝난다`() {
        fixture.switchActiveCohort(null)

        assertThatThrownBy { service.replaceAvailableTimes(memberId, listOf(line(listOf(MONDAY), "19:00", "21:00")), true) }
            .isInstanceOf(CohortNotFoundException::class.java)
        assertThat(fixture.events.filter { it.startsWith("save") }).isEmpty()
    }

    @Test
    fun `명함이 없어도 가능한 시간은 저장하고 닫을 수 있지만 열기는 COFFEE_CHAT_SETTING-409-02 로 거절된다`() {
        val noCard = fixture.addMember(2L, card = false)

        val saved = service.replaceAvailableTimes(noCard, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        assertThat(saved.isOpen).isFalse()
        assertThat(saved.availableTimes).hasSize(1)
        // 닫힘을 명시해 보내는 저장과 닫기 요청도 명함을 묻지 않는다.
        service.replaceAvailableTimes(noCard, listOf(line(listOf(TUESDAY), "19:00", "21:00")), isOpen = false)
        assertThat(service.changeOpen(noCard, false).isOpen).isFalse()
        assertThat(fixture.events.filter { it.startsWith("card") }).isEmpty()

        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) { service.changeOpen(noCard, true) }

        val stored = fixture.stored(noCard)!!
        assertThat(stored.isOpen).isFalse()
        assertThat(stored.availableTimes.single().daysOfWeek).containsExactly(TUESDAY)
    }

    @Test
    fun `명함 없이 가능한 시간 교체와 함께 열려고 하면 요청 전체가 거절되어 가능한 시간도 바뀌지 않는다`() {
        val noCard = fixture.addMember(2L, card = false)
        val neverSaved = fixture.addMember(3L, card = false)
        service.replaceAvailableTimes(noCard, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        fixture.events.clear()

        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) {
            service.replaceAvailableTimes(noCard, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = true)
        }
        // 회원 행 잠금 → 활성 기수 → 자격 → 설정 조회 → 명함 확인에서 끝난다. 저장소에 쓰지 않는다.
        assertThat(fixture.events).containsExactly("lock:2", "cohort", "eligible:2", "find:2", "card:2")
        val stored = fixture.stored(noCard)!!
        assertThat(stored.isOpen).isFalse()
        assertThat(stored.availableTimes.single().daysOfWeek).containsExactly(MONDAY)

        // 처음 저장하는 회원이면 설정 행 자체가 생기지 않는다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) {
            service.replaceAvailableTimes(neverSaved, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = true)
        }
        assertThat(fixture.stored(neverSaved)).isNull()
    }

    @Test
    fun `명함을 등록하면 거절되던 열기 요청이 그대로 성공한다`() {
        val member = fixture.addMember(2L, card = false)
        service.replaceAvailableTimes(member, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) { service.changeOpen(member, true) }

        fixture.cards.register(member)

        assertThat(service.changeOpen(member, true).isOpen).isTrue()
        service.changeOpen(member, false)
        val reopened = service.replaceAvailableTimes(member, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = true)
        assertThat(reopened.isOpen).isTrue()
        assertThat(fixture.stored(member)!!.availableTimes.single().daysOfWeek).containsExactly(FRIDAY)
    }

    @Test
    fun `명함이 비공개면 열기만 COFFEE_CHAT_SETTING-409-03 으로 거절되고 시간 저장과 닫기는 된다`() {
        val member = fixture.addMember(2L, card = false)
        fixture.cards.register(member, isPublic = false)

        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) { service.changeOpen(member, true) }
        service.replaceAvailableTimes(member, listOf(line(listOf(MONDAY), "19:00", "21:00")), isOpen = null)
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD) { service.changeOpen(member, true) }
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD) {
            service.replaceAvailableTimes(member, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = true)
        }
        assertThat(fixture.stored(member)!!.availableTimes.single().daysOfWeek).containsExactly(MONDAY)
        assertThat(service.changeOpen(member, false).isOpen).isFalse()

        fixture.cards.register(member, isPublic = true)

        assertThat(service.changeOpen(member, true).isOpen).isTrue()
    }

    @Test
    fun `가능한 시간이 없어 거절되던 열기 요청은 명함이 없어도 기존과 같은 COFFEE_CHAT_SETTING-409-01 이다`() {
        val noCard = fixture.addMember(2L, card = false)

        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) { service.changeOpen(noCard, true) }
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) {
            service.replaceAvailableTimes(noCard, emptyList(), isOpen = true)
        }

        // 이미 거절되는 요청에는 명함을 묻지 않는다.
        assertThat(fixture.events.filter { it.startsWith("card") }).isEmpty()
        assertThat(fixture.stored(noCard)).isNull()
    }

    @Test
    fun `명함 없이 이미 열려 있는 설정은 시간 교체와 닫기와 마지막 시간 삭제를 막지 않고 다시 여는 요청만 막는다`() {
        // 명함 없이 열 수 없게 되기 전에 만들어진 행: 명함 없음, 열림, 가능한 시간 한 줄.
        val legacy = fixture.addMember(2L, card = false)
        val monday = CoffeeChatAvailableTime.of(setOf(MONDAY), 19 * 60, 21 * 60, null)
        fixture.settings.save(CoffeeChatSetting.restore(legacy, COHORT, true, listOf(monday)))

        // 열림을 건드리지 않는 시간 교체는 된다. 열림은 그대로 남는다(목록 노출과 신청 수신은 명함 조건이 따로 막는다).
        val replaced = service.replaceAvailableTimes(legacy, listOf(line(listOf(FRIDAY), "10:00", "11:00")), isOpen = null)
        assertThat(replaced.isOpen).isTrue()
        assertThat(replaced.autoClosed).isFalse()

        // 이미 열려 있어도 열기를 요청하면 명함이 필요하다. 거절된 요청은 가능한 시간을 바꾸지 않는다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) { service.changeOpen(legacy, true) }
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD) {
            service.replaceAvailableTimes(legacy, listOf(line(listOf(SATURDAY), "10:00", "11:00")), isOpen = true)
        }
        assertThat(fixture.stored(legacy)!!.availableTimes.single().daysOfWeek).containsExactly(FRIDAY)
        assertThat(fixture.stored(legacy)!!.isOpen).isTrue()

        // 마지막 가능한 시간을 지우면 자동으로 닫힌다.
        val cleared = service.replaceAvailableTimes(legacy, emptyList(), isOpen = null)
        assertThat(cleared.isOpen).isFalse()
        assertThat(cleared.autoClosed).isTrue()

        // 다시 열려 있는 상태를 만들어 닫기도 확인한다.
        fixture.settings.save(CoffeeChatSetting.restore(legacy, COHORT, true, listOf(monday)))
        assertThat(service.changeOpen(legacy, false).isOpen).isFalse()
        assertThat(fixture.stored(legacy)!!.isOpen).isFalse()
        assertThat(fixture.stored(legacy)!!.availableTimes).hasSize(1)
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
