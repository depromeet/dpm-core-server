package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.cohort.application.exception.CohortExceptionCode
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.CORE
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.DEEPER
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.MONDAY_EVENING
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.ORGANIZER
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.SATURDAY_MORNING
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.line
import core.persistence.member.repository.MemberRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.DayOfWeek

/**
 * 배포 DDL(외래키·CHECK 포함) 위에서 커피챗 설정의 저장 구조를 검증한다.
 * - 회원 영구 삭제가 외래키(ON DELETE CASCADE)로 설정과 가능한 시간을 함께 지우는지
 * - DB CHECK 가 애플리케이션 검증과 같은 경계를 지키는지
 * - 설정이 기수마다 따로이고, 현재 기수 활동 회원만 쓰고 읽히는지
 * 동시 요청과 잠금 순서는 [CoffeeChatSettingConcurrencyMySqlIntegrationTest] 가 맡는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatSettingMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatSettingMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatSettingCommandService

    @Autowired lateinit var businessCards: BusinessCardCommandService

    @Autowired lateinit var queryService: CoffeeChatSettingQueryService

    @Autowired lateinit var settings: CoffeeChatSettingPersistencePort

    @Autowired lateinit var cohortQueries: CohortQueryUseCase

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var members: MemberRepository

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatSettingMySqlFixture

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatSettingMySqlFixture(jdbc)
        fixture.reset()
    }

    @Test
    fun `테스트 스키마의 두 테이블에는 배포 DDL 의 외래키와 CHECK 가 걸려 있다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.TABLE_NAME, rc.CONSTRAINT_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc " +
                    "where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('coffee_chat_settings', 'coffee_chat_available_times') order by rc.TABLE_NAME",
            ).map { row -> listOf("TABLE_NAME", "CONSTRAINT_NAME", "REFERENCED_TABLE_NAME", "DELETE_RULE").map { row[it].toString() } }
        assertThat(foreignKeys).containsExactly(
            listOf("coffee_chat_available_times", "fk_coffee_chat_available_times_setting", "coffee_chat_settings", "CASCADE"),
            listOf("coffee_chat_settings", "fk_coffee_chat_settings_member", "members", "CASCADE"),
        )

        val checks =
            jdbc.queryForList(
                "select tc.CONSTRAINT_NAME, tc.ENFORCED from information_schema.TABLE_CONSTRAINTS tc " +
                    "where tc.CONSTRAINT_SCHEMA = database() and tc.TABLE_NAME = 'coffee_chat_available_times' " +
                    "and tc.CONSTRAINT_TYPE = 'CHECK' order by tc.CONSTRAINT_NAME",
            ).map { row -> row["CONSTRAINT_NAME"].toString() to row["ENFORCED"].toString() }
        assertThat(checks).containsExactly(
            "chk_coffee_chat_available_times_days" to "YES",
            "chk_coffee_chat_available_times_range" to "YES",
        )
    }

    @Test
    fun `조회용 저장소 조회는 자격과 설정 가능한 시간을 SELECT 한 문장으로 읽는다`() {
        // 문장 하나는 한 시점의 스냅샷을 보므로, 한 문장으로 읽으면 읽는 도중 커밋된 변경이 섞이지 않는다.
        // 같은 연결의 Com_select(이 세션이 실행한 SELECT 문 수)로 문장 수를 직접 센다.
        fixture.activeMember(1)
        fixture.activeMember(2)
        fixture.member(3, status = "PENDING")
        val memberId = MemberId(1)
        val cohortId = CohortId(CURRENT_COHORT)
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)

        val (selects, setting) = countingSelects { settings.findActiveMemberSetting(memberId, cohortId) }
        assertThat(selects).describedAs("조회용 조회의 SELECT 문 수").isEqualTo(1)
        assertThat(setting!!.isOpen).isTrue()
        assertThat(setting.availableTimes.map { it.startMinute to it.endMinute })
            .containsExactly(19 * 60 to 21 * 60, 10 * 60 to 12 * 60)

        // 설정을 저장한 적 없는 활동 회원(닫힘·빈 목록)과 자격 없는 회원(null)도 한 문장으로 가른다.
        val (selectsWithoutSetting, initial) = countingSelects { settings.findActiveMemberSetting(MemberId(2), cohortId) }
        assertThat(selectsWithoutSetting).isEqualTo(1)
        assertThat(initial!!.isOpen).isFalse()
        assertThat(initial.availableTimes).isEmpty()
        val (selectsNotEligible, notEligible) = countingSelects { settings.findActiveMemberSetting(MemberId(3), cohortId) }
        assertThat(selectsNotEligible).isEqualTo(1)
        assertThat(notEligible).isNull()

        // 대조: 변경 경로용 조회는 설정 행과 가능한 시간을 따로 읽는다. 이 값이 2 이므로 위 숫자가 실제 문장 수다.
        val (selectsForUpdatePath, _) = countingSelects { settings.findByMemberIdAndCohortId(memberId, cohortId) }
        assertThat(selectsForUpdatePath).describedAs("변경 경로용 조회의 SELECT 문 수").isEqualTo(2)
    }

    @Test
    fun `저장한 줄은 요일 묶음과 순서 그대로 복원되고 끝 시각 24시도 그대로 돌아온다`() {
        fixture.activeMember(1)
        fixture.activeMember(2)
        val memberId = MemberId(1)
        assertThat(queryService.getMySetting(memberId).isOpen).isFalse()
        assertThat(queryService.getMySetting(memberId).availableTimes).isEmpty()
        assertThat(fixture.settingCount(1)).isZero()

        val saved =
            commandService.replaceAvailableTimes(
                memberId,
                listOf(
                    line(listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.THURSDAY), "19:00", "21:30", "저녁만 가능해요 \uD83D\uDE00"),
                    line(DayOfWeek.values().toList(), "00:00", "00:30"),
                    line(listOf(DayOfWeek.SATURDAY), "23:30", "24:00"),
                ),
                isOpen = true,
            )

        val read = queryService.getMySetting(memberId)
        assertThat(read.isOpen).isTrue()
        assertThat(read.availableTimes).isEqualTo(saved.availableTimes)
        assertThat(read.availableTimes.map { it.daysOfWeek })
            .containsExactly(
                listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY, DayOfWeek.SUNDAY),
                DayOfWeek.values().toList(),
                listOf(DayOfWeek.SATURDAY),
            )
        assertThat(read.availableTimes.map { Triple(it.startTime, it.endTime, it.memo) })
            .containsExactly(
                Triple("19:00", "21:30", "저녁만 가능해요 \uD83D\uDE00"),
                Triple("00:00", "00:30", null),
                Triple("23:30", "24:00", null),
            )
        assertThat(fixture.count("select max(end_minute) from coffee_chat_available_times")).isEqualTo(1440)
        assertThat(queryService.findOpenMemberIds(listOf(memberId, MemberId(2)))).containsExactly(memberId)

        // 다시 저장하면 이전 줄은 남지 않고 설정 행은 그대로 하나다.
        commandService.replaceAvailableTimes(memberId, listOf(line(listOf(DayOfWeek.FRIDAY), "09:00", "10:00")), isOpen = null)
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)
        assertThat(fixture.settingCount(1)).isEqualTo(1)
    }

    @Test
    fun `메모는 이모지를 포함해 255글자까지 저장되고 컬럼 크기를 넘지 않는다`() {
        fixture.activeMember(1)
        val memo = "\uD83D\uDE00".repeat(255)

        commandService.replaceAvailableTimes(MemberId(1), listOf(line(listOf(DayOfWeek.MONDAY), "19:00", "21:00", memo)), isOpen = null)

        assertThat(queryService.getMySetting(MemberId(1)).availableTimes.single().memo).isEqualTo(memo)
        assertThat(fixture.count("select char_length(memo) from coffee_chat_available_times")).isEqualTo(255)
        assertCode(CoffeeChatSettingExceptionCode.MEMO_TOO_LONG) {
            commandService.replaceAvailableTimes(
                MemberId(1),
                listOf(line(listOf(DayOfWeek.MONDAY), "19:00", "21:00", memo + "가")),
                isOpen = null,
            )
        }
    }

    @Test
    fun `회원을 영구 삭제하면 모든 기수의 설정과 가능한 시간이 함께 지워지고 다른 회원 것은 남는다`() {
        // 1번은 이전 기수와 현재 기수 양쪽에 설정이 있고, 2번은 현재 기수에만 있다.
        fixture.activeMember(1)
        fixture.activeMember(2)
        fixture.insertSetting(memberId = 1, cohortId = PREVIOUS_COHORT, open = true, lines = 3)
        commandService.replaceAvailableTimes(MemberId(1), listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
        commandService.replaceAvailableTimes(MemberId(2), listOf(MONDAY_EVENING), isOpen = true)
        assertThat(fixture.settingCount(1)).isEqualTo(2)
        assertThat(fixture.availableTimeCount(1)).isEqualTo(5)

        readCommitted().executeWithoutResult { purge(1) }

        assertThat(fixture.count("select count(*) from members where member_id = 1")).isZero()
        assertThat(fixture.settingCount(1)).isZero()
        assertThat(fixture.count("select count(*) from coffee_chat_settings")).isEqualTo(1)
        assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isEqualTo(1)
        assertThat(fixture.orphanRows()).isZero()
        // 다른 회원의 설정은 그대로 읽힌다.
        val other = queryService.getMySetting(MemberId(2))
        assertThat(other.isOpen).isTrue()
        assertThat(other.availableTimes).hasSize(1)
        assertThat(queryService.findOpenMemberIds(listOf(MemberId(1), MemberId(2)))).containsExactly(MemberId(2))
    }

    @Test
    fun `영구 삭제 트랜잭션이 롤백되면 회원과 설정 가능한 시간이 그대로 남는다`() {
        fixture.activeMember(1)
        fixture.insertSetting(memberId = 1, cohortId = PREVIOUS_COHORT, open = true, lines = 2)
        commandService.replaceAvailableTimes(MemberId(1), listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)

        readCommitted().executeWithoutResult { status ->
            purge(1)
            // 같은 트랜잭션 안에서는 이미 지워진 것으로 보인다.
            assertThat(fixture.settingCount(1)).isZero()
            assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isZero()
            status.setRollbackOnly()
        }

        assertThat(fixture.count("select count(*) from members where member_id = 1")).isEqualTo(1)
        assertThat(fixture.settingCount(1)).isEqualTo(2)
        assertThat(fixture.availableTimeCount(1)).isEqualTo(4)
        val setting = queryService.getMySetting(MemberId(1))
        assertThat(setting.isOpen).isTrue()
        assertThat(setting.availableTimes).hasSize(2)
    }

    @Test
    fun `이미 영구 삭제된 회원의 저장 요청은 외래키 오류가 아니라 MEMBER-404-04 로 끝나고 행을 남기지 않는다`() {
        fixture.activeMember(1)
        readCommitted().executeWithoutResult { purge(1) }

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) {
            commandService.replaceAvailableTimes(MemberId(1), listOf(MONDAY_EVENING), isOpen = true)
        }
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { commandService.changeOpen(MemberId(1), false) }
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { queryService.getMySetting(MemberId(1)) }

        assertThat(fixture.count("select count(*) from coffee_chat_settings")).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `DB 는 없는 회원의 설정과 없는 설정의 가능한 시간 그리고 같은 회원 기수의 두 번째 설정을 거절한다`() {
        fixture.activeMember(1)
        val settingId = fixture.insertSetting(memberId = 1, cohortId = CURRENT_COHORT, open = false, lines = 1)

        assertRejected("fk_coffee_chat_settings_member") { fixture.insertSetting(memberId = 999, cohortId = CURRENT_COHORT, open = false, lines = 0) }
        assertRejected("fk_coffee_chat_available_times_setting") { insertTime(settingId + 1000, mask = 1, start = 0, end = 30) }
        assertRejected("uk_coffee_chat_settings_member_cohort") {
            fixture.insertSetting(memberId = 1, cohortId = CURRENT_COHORT, open = false, lines = 0)
        }
        // 같은 회원이라도 기수가 다르면 따로 저장된다.
        fixture.insertSetting(memberId = 1, cohortId = PREVIOUS_COHORT, open = false, lines = 0)
        assertThat(fixture.settingCount(1)).isEqualTo(2)
    }

    @Test
    fun `DB CHECK 는 애플리케이션 검증과 같은 경계로 잘못된 가능한 시간 행을 거절한다`() {
        fixture.activeMember(1)
        val settingId = fixture.insertSetting(memberId = 1, cohortId = CURRENT_COHORT, open = false, lines = 0)

        // 요일: 빈 요일(0), 일곱 요일 밖의 비트(128)
        listOf(0, 128, -1).forEach { mask ->
            assertRejected("chk_coffee_chat_available_times_days") { insertTime(settingId, mask = mask, start = 600, end = 660) }
        }
        // 시각: 30분 단위 위반, 끝 ≤ 시작, 1440 초과, 24:00 시작, 음수
        listOf(
            615 to 660,
            600 to 645,
            600 to 600,
            660 to 600,
            1320 to 120,
            1410 to 1470,
            1440 to 1440,
            1440 to 1470,
            -30 to 30,
        ).forEach { (start, end) ->
            assertRejected("chk_coffee_chat_available_times_range") { insertTime(settingId, mask = 1, start = start, end = end) }
        }
        assertThat(fixture.availableTimeCount(1)).isZero()

        // 경계 안쪽은 받는다: 하루의 첫 칸, 마지막 칸(23:30 ~ 24:00), 하루 전체, 일곱 요일 전부.
        insertTime(settingId, mask = 1, start = 0, end = 30)
        insertTime(settingId, mask = 64, start = 1410, end = 1440)
        insertTime(settingId, mask = 127, start = 0, end = 1440)
        assertThat(fixture.availableTimeCount(1)).isEqualTo(3)
    }

    @Test
    fun `기수가 바뀌면 이전 기수에서 열어 둔 회원도 닫힘과 빈 목록에서 시작하고 이전 기록은 남는다`() {
        // 이전 기수가 활성일 때 열어 둔다.
        fixture.activateCohort(PREVIOUS_COHORT)
        fixture.activeMember(1, cohortId = PREVIOUS_COHORT)
        val memberId = MemberId(1)
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
        assertThat(queryService.isOpen(memberId)).isTrue()
        val previousSettingId = fixture.settingId(1, PREVIOUS_COHORT)

        // 새 기수가 시작되고 같은 회원이 새 기수에서도 활동한다.
        fixture.activateCohort(CURRENT_COHORT)
        fixture.join(1, CURRENT_COHORT)

        val fresh = queryService.getMySetting(memberId)
        assertThat(fresh.isOpen).isFalse()
        assertThat(fresh.availableTimes).isEmpty()
        assertThat(queryService.isOpen(memberId)).isFalse()
        assertThat(queryService.findOpenMemberIds(listOf(memberId))).isEmpty()
        assertThat(queryService.getSetting(memberId).availableTimes).isEmpty()
        // 가능한 시간이 넘어오지 않았으므로 새 기수에서는 바로 열 수 없다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME) { commandService.changeOpen(memberId, true) }
        // 조회와 거절된 열기만으로는 새 기수 행을 만들지 않는다.
        assertThat(fixture.settingCount(1)).isEqualTo(1)

        // 새 기수에서 저장·삭제해도 이전 기수 행은 바뀌지 않는다.
        commandService.replaceAvailableTimes(memberId, listOf(line(listOf(DayOfWeek.FRIDAY), "10:00", "11:00")), isOpen = true)
        assertThat(queryService.isOpen(memberId)).isTrue()
        assertThat(fixture.settingCount(1)).isEqualTo(2)
        assertThat(fixture.settingId(1, PREVIOUS_COHORT)).isEqualTo(previousSettingId)
        assertThat(fixture.availableTimeCount(1, PREVIOUS_COHORT)).isEqualTo(2)
        assertThat(fixture.availableTimeCount(1, CURRENT_COHORT)).isEqualTo(1)

        val cleared = commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
        assertThat(cleared.autoClosed).isTrue()
        assertThat(isOpenInDb(1, CURRENT_COHORT)).isFalse()
        assertThat(isOpenInDb(1, PREVIOUS_COHORT)).isTrue()
        assertThat(fixture.availableTimeCount(1, PREVIOUS_COHORT)).isEqualTo(2)
    }

    @Test
    fun `활성 기수가 없으면 번호가 가장 큰 기수에 활동 행이 남은 회원도 설정을 만들거나 바꿀 수 없다`() {
        // 기수 행은 둘(18, 19) 다 남아 있고 활성 기수만 없다. 대체가 있는 활성 기수 조회는 이때 19 를 돌려준다.
        fixture.activeMember(1)
        fixture.activeMember(2)
        val saved = MemberId(1)
        val neverSaved = MemberId(2)
        commandService.replaceAvailableTimes(saved, listOf(MONDAY_EVENING), isOpen = true)
        fixture.deactivateAllCohorts()
        assertThat(cohortQueries.findActiveCohortId()).isNull()
        assertThat(cohortQueries.getActiveCohortId()).isEqualTo(CohortId(CURRENT_COHORT))
        // 회원의 19기 소속·역할·활동 상태는 그대로다. 저장소에 19기를 직접 넘기면 여전히 자격 있는 회원으로 읽힌다.
        assertThat(settings.findActiveMemberSetting(neverSaved, CohortId(CURRENT_COHORT))).isNotNull()

        listOf(saved, neverSaved).forEach { member ->
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "열림 변경 ${member.value}") { commandService.changeOpen(member, false) }
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "가능 시간 교체 ${member.value}") {
                commandService.replaceAvailableTimes(member, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
            }
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "빈 목록 교체 ${member.value}") {
                commandService.replaceAvailableTimes(member, emptyList(), isOpen = null)
            }
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "본인 설정 조회 ${member.value}") { queryService.getMySetting(member) }
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "설정 조회 포트 ${member.value}") { queryService.getSetting(member) }
            // 판정용 조회는 예외 없이 닫힘이다. 이전 기수에 열어 둔 설정이 남아 있어도 마찬가지다.
            assertThat(queryService.isOpen(member)).isFalse()
        }
        assertThat(queryService.findOpenMemberIds(listOf(saved, neverSaved))).isEmpty()

        // 저장한 적 없는 회원에게 행이 생기지 않았고, 이미 있던 19기 설정은 열림·줄 그대로다.
        assertThat(fixture.settingCount(2)).isZero()
        assertThat(fixture.availableTimeCount(2)).isZero()
        assertThat(fixture.totalSettingCount()).isEqualTo(1)
        assertThat(fixture.totalAvailableTimeCount()).isEqualTo(1)
        assertThat(isOpenInDb(1, CURRENT_COHORT)).isTrue()

        // 활성 기수가 돌아오면 기존 동작 그대로다.
        fixture.activateCohort(CURRENT_COHORT)
        assertThat(queryService.isOpen(saved)).isTrue()
        assertThat(queryService.findOpenMemberIds(listOf(saved, neverSaved))).containsExactly(saved)
        assertThat(queryService.getMySetting(neverSaved).availableTimes).isEmpty()
        commandService.replaceAvailableTimes(neverSaved, listOf(SATURDAY_MORNING), isOpen = true)
        assertThat(fixture.availableTimeCount(2, CURRENT_COHORT)).isEqualTo(1)
    }

    @Test
    fun `기수를 받는 조회 포트는 활성 기수와 무관하게 넘겨받은 기수의 설정만 읽는다`() {
        fixture.activeMember(1)
        val memberId = MemberId(1)
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        assertThat(queryService.isOpen(memberId, CohortId(CURRENT_COHORT))).isTrue()
        assertThat(queryService.getSetting(memberId, CohortId(CURRENT_COHORT)).availableTimes).hasSize(1)
        // 소속이 없는 기수로 물으면 닫힘·빈 목록이다.
        assertThat(queryService.isOpen(memberId, CohortId(PREVIOUS_COHORT))).isFalse()
        val previous = queryService.getSetting(memberId, CohortId(PREVIOUS_COHORT))
        assertThat(previous.isOpen).isFalse()
        assertThat(previous.availableTimes).isEmpty()
    }

    @Test
    fun `기수 삭제 전 참조 검사는 커피챗 설정 행만 남은 기수도 참조가 있는 기수로 본다`() {
        // coffee_chat_settings 의 cohort_id 는 물리 외래키가 없는 논리 참조라, 이 검사가 빠뜨리면 설정 행만 남은 기수가 지워진다.
        val settingOnlyCohort = 20L
        val emptyCohort = 21L
        jdbc.update(
            "insert into cohorts (cohort_id, value, is_active, created_at, updated_at) " +
                "values (?, '20', false, 0, 0), (?, '21', false, 0, 0)",
            settingOnlyCohort,
            emptyCohort,
        )
        fixture.activeMember(1)

        // 설정이 없는 기수는 기존 결과 그대로다: 소속 행이 있는 19기는 true, 아무 행도 없는 기수는 false.
        assertThat(cohorts.hasAnyReference(CohortId(CURRENT_COHORT))).isTrue()
        assertThat(cohorts.hasAnyReference(CohortId(PREVIOUS_COHORT))).isFalse()
        assertThat(cohorts.hasAnyReference(CohortId(settingOnlyCohort))).isFalse()
        assertThat(cohorts.hasAnyReference(CohortId(emptyCohort))).isFalse()

        // 소속·역할·활동 행 없이 설정 행만 있는 기수. 닫힌 설정이어도, 가능한 시간이 없어도 참조다.
        fixture.insertSetting(1, settingOnlyCohort, open = false, lines = 0)

        assertThat(cohorts.hasAnyReference(CohortId(settingOnlyCohort))).isTrue()
        assertThat(cohorts.hasAnyReference(CohortId(emptyCohort))).isFalse()
        assertThat(cohorts.hasAnyReference(CohortId(PREVIOUS_COHORT))).isFalse()

        // 설정 행이 사라지면(회원 영구 삭제) 다시 참조가 없는 기수다.
        readCommitted().executeWithoutResult { purge(1) }
        assertThat(cohorts.hasAnyReference(CohortId(settingOnlyCohort))).isFalse()
    }

    @Test
    fun `명함이 없는 회원은 가능한 시간을 저장하고 조회할 수 있지만 열 수는 없고 거절된 요청은 아무 행도 바꾸지 않는다`() {
        fixture.activeMember(1, card = false)
        fixture.activeMember(2, card = false)
        val memberId = MemberId(1)
        val neverSaved = MemberId(2)

        // 가능한 시간 저장(열지 않음)과 조회는 명함이 없어도 된다.
        val saved = commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = null)
        assertThat(saved.isOpen).isFalse()
        assertThat(queryService.getMySetting(memberId).availableTimes).hasSize(1)

        // 열어두기 변경으로 켜기
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD, "토글 켜기") {
            commandService.changeOpen(memberId, true)
        }
        // 가능한 시간 교체와 함께 열기: 요청 전체가 거절되어 가능한 시간도 그대로다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD, "교체와 함께 열기") {
            commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
        }
        assertThat(isOpenInDb(1, CURRENT_COHORT)).isFalse()
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)
        assertThat(queryService.isOpen(memberId)).isFalse()

        // 처음 저장하는 회원이 열기와 함께 보내면 설정 행도 가능한 시간도 생기지 않는다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD, "첫 저장과 함께 열기") {
            commandService.replaceAvailableTimes(neverSaved, listOf(MONDAY_EVENING), isOpen = true)
        }
        assertThat(fixture.settingCount(2)).isZero()
        assertThat(fixture.availableTimeCount(2)).isZero()

        // 가능한 시간이 없어 거절되던 요청의 코드는 그대로다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME, "시간 없이 켜기") {
            commandService.changeOpen(neverSaved, true)
        }

        // 닫기와 가능한 시간 전체 삭제는 명함이 없어도 된다.
        assertThat(commandService.changeOpen(memberId, false).isOpen).isFalse()
        val cleared = commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
        assertThat(cleared.isOpen).isFalse()
        assertThat(fixture.availableTimeCount(1)).isZero()

        // 명함을 등록하면 같은 요청이 성공한다.
        fixture.card(1)
        val opened = commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)
        assertThat(opened.isOpen).isTrue()
        assertThat(commandService.changeOpen(memberId, false).isOpen).isFalse()
        assertThat(commandService.changeOpen(memberId, true).isOpen).isTrue()
        assertThat(queryService.isOpen(memberId)).isTrue()
    }

    @Test
    fun `명함을 비공개로 바꾸면 모든 기수의 열린 설정이 닫히고 가능한 시간은 남으며 다시 공개해도 열리지 않는다`() {
        fixture.activeMember(1)
        fixture.activeMember(2)
        fixture.join(1, PREVIOUS_COHORT)
        fixture.insertSetting(1, PREVIOUS_COHORT, open = true, lines = 1)
        val memberId = MemberId(1)
        listOf(memberId, MemberId(2)).forEach { commandService.replaceAvailableTimes(it, listOf(MONDAY_EVENING), isOpen = true) }

        businessCards.changeMyVisibility(memberId, isPublic = false)

        assertThat(isOpenInDb(1, CURRENT_COHORT)).isFalse()
        assertThat(isOpenInDb(1, PREVIOUS_COHORT)).isFalse()
        assertThat(fixture.availableTimeCount(1)).isEqualTo(2)
        assertThat(isOpenInDb(2, CURRENT_COHORT)).describedAs("다른 회원").isTrue()
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD, "비공개에서 켜기") {
            commandService.changeOpen(memberId, true)
        }
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD, "비공개에서 교체와 함께 켜기") {
            commandService.replaceAvailableTimes(memberId, listOf(SATURDAY_MORNING), isOpen = true)
        }
        // 가능한 시간 저장은 비공개에서도 된다.
        assertThat(commandService.replaceAvailableTimes(memberId, listOf(SATURDAY_MORNING), isOpen = null).isOpen).isFalse()

        businessCards.changeMyVisibility(memberId, isPublic = true)
        assertThat(isOpenInDb(1, CURRENT_COHORT)).describedAs("다시 공개").isFalse()

        // 커피챗만 닫으면 명함은 공개로 남는다.
        assertThat(commandService.changeOpen(memberId, true).isOpen).isTrue()
        commandService.changeOpen(memberId, false)
        assertThat(fixture.count("select count(*) from business_cards where member_id = 1 and is_public = true")).isOne()
    }

    @Test
    fun `커피챗 설정이 없는 회원도 명함을 비공개로 바꿀 수 있고 설정 행은 생기지 않는다`() {
        fixture.activeMember(1)

        businessCards.changeMyVisibility(MemberId(1), isPublic = false)

        assertThat(fixture.settingCount(1)).isZero()
    }

    @Test
    fun `명함 없이 이미 열려 있는 설정 행은 닫기와 시간 교체와 마지막 시간 삭제를 막지 않고 다시 여는 요청만 막는다`() {
        // 명함 없이는 열 수 없게 되기 전에 만들어졌거나 직접 넣은 행.
        fixture.activeMember(1, card = false)
        fixture.activeMember(2, card = false)
        fixture.insertSetting(1, CURRENT_COHORT, open = true, lines = 2)
        fixture.insertSetting(2, CURRENT_COHORT, open = true, lines = 1)
        val memberId = MemberId(1)

        // 열림을 건드리지 않는 시간 교체는 된다. 열림 값은 그대로 남는다.
        val replaced = commandService.replaceAvailableTimes(memberId, listOf(SATURDAY_MORNING), isOpen = null)
        assertThat(replaced.isOpen).isTrue()
        assertThat(replaced.autoClosed).isFalse()
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)

        // 이미 열려 있어도 열기를 요청하면 명함이 필요하다.
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD, "다시 켜기") {
            commandService.changeOpen(memberId, true)
        }
        assertCode(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_BUSINESS_CARD, "교체와 함께 켜기") {
            commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
        }
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)
        assertThat(isOpenInDb(1, CURRENT_COHORT)).isTrue()

        // 마지막 가능한 시간을 지우면 자동으로 닫힌다.
        val cleared = commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
        assertThat(cleared.autoClosed).isTrue()
        assertThat(isOpenInDb(1, CURRENT_COHORT)).isFalse()

        // 닫기도 된다.
        assertThat(commandService.changeOpen(MemberId(2), false).isOpen).isFalse()
        assertThat(isOpenInDb(2, CURRENT_COHORT)).isFalse()
        assertThat(fixture.availableTimeCount(2)).isEqualTo(1)
        assertThat(fixture.openWithoutAvailableTime()).isZero()
    }

    @Test
    fun `현재 기수 활동 회원만 설정을 조회하고 바꿀 수 있으며 운영진과 코어도 같은 기준으로 쓸 수 있다`() {
        fixture.activeMember(1, roleId = DEEPER)
        fixture.activeMember(2, roleId = ORGANIZER)
        fixture.activeMember(3, roleId = CORE)
        seedIneligibleMembers()

        // 디퍼·운영진·코어는 저장하고 열 수 있다.
        ELIGIBLE.forEach { id ->
            val saved = commandService.replaceAvailableTimes(MemberId(id), listOf(MONDAY_EVENING), isOpen = true)
            assertThat(saved.isOpen).describedAs("회원 $id").isTrue()
            assertThat(queryService.getMySetting(MemberId(id)).isOpen).describedAs("회원 $id").isTrue()
        }

        INELIGIBLE.forEach { (id, reason) ->
            val memberId = MemberId(id)
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, reason) { queryService.getMySetting(memberId) }
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, reason) { commandService.changeOpen(memberId, false) }
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, reason) {
                commandService.replaceAvailableTimes(memberId, listOf(SATURDAY_MORNING), isOpen = true)
            }
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, reason) {
                commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
            }
        }
        // 거절된 요청은 자격 없는 회원의 기존 행을 건드리지 않았다(열림 1줄 그대로).
        INELIGIBLE.keys.forEach { id ->
            assertThat(isOpenInDb(id, CURRENT_COHORT)).describedAs("회원 $id").isTrue()
            assertThat(fixture.availableTimeCount(id, CURRENT_COHORT)).describedAs("회원 $id").isEqualTo(1)
        }
    }

    @Test
    fun `자격을 잃은 회원은 열어 둔 설정이 남아 있어도 조회 포트에서 닫힘으로 보이고 후보에서 빠진다`() {
        fixture.activeMember(1, roleId = DEEPER)
        fixture.activeMember(2, roleId = ORGANIZER)
        fixture.activeMember(3, roleId = CORE)
        ELIGIBLE.forEach { commandService.replaceAvailableTimes(MemberId(it), listOf(MONDAY_EVENING), isOpen = true) }
        seedIneligibleMembers()
        val everyone = (ELIGIBLE + INELIGIBLE.keys + 999L).map(::MemberId)

        assertThat(queryService.findOpenMemberIds(everyone)).containsExactlyInAnyOrderElementsOf(ELIGIBLE.map(::MemberId))
        INELIGIBLE.forEach { (id, reason) ->
            assertThat(queryService.isOpen(MemberId(id))).describedAs(reason).isFalse()
            val setting = queryService.getSetting(MemberId(id))
            assertThat(setting.isOpen).describedAs(reason).isFalse()
            assertThat(setting.availableTimes).describedAs(reason).isEmpty()
        }
        assertThat(queryService.isOpen(MemberId(999))).isFalse()

        // 자격이 있던 회원이 활동 정지되면 그 순간부터 후보에서 빠지고, 다시 활동하면 설정 그대로 돌아온다.
        jdbc.update("update member_cohort_activities set status = 'SUSPENDED' where member_id = 1 and cohort_id = ?", CURRENT_COHORT)
        assertThat(queryService.isOpen(MemberId(1))).isFalse()
        assertThat(queryService.findOpenMemberIds(everyone)).containsExactlyInAnyOrder(MemberId(2), MemberId(3))
        jdbc.update("update member_cohort_activities set status = 'ACTIVE' where member_id = 1 and cohort_id = ?", CURRENT_COHORT)
        assertThat(queryService.isOpen(MemberId(1))).isTrue()
    }

    /**
     * 현재 기수 자격이 없는 회원들. 모두 현재 기수 설정 행(열림, 1줄)이 DB 에 남아 있는 상태로 만든다.
     * (자격을 잃기 전에 열어 두었거나 데이터가 어긋난 경우를 가정한다.)
     */
    private fun seedIneligibleMembers() {
        // 이전 기수에만 소속: 이전 기수 자격은 온전하지만 현재 기수 소속이 없다.
        fixture.activeMember(11, cohortId = PREVIOUS_COHORT)
        // 가입 승인 대기: 기수에는 들어와 있지만 승인 전이라 역할·활동 행이 없다.
        fixture.member(12, status = "PENDING")
        fixture.join(12, CURRENT_COHORT, roleId = null, activity = null)
        // 역할 미배정: 운영진이 타입을 UNASSIGNED 로 바꿔 현재 기수 역할만 없다.
        fixture.member(13)
        fixture.join(13, CURRENT_COHORT, roleId = null)
        // 활동 정지·종료
        fixture.member(14)
        fixture.join(14, CURRENT_COHORT, activity = "SUSPENDED")
        fixture.member(15)
        fixture.join(15, CURRENT_COHORT, activity = "ENDED")
        // 탈퇴, 소프트 삭제
        fixture.member(16, status = "WITHDRAWN")
        fixture.join(16, CURRENT_COHORT)
        fixture.member(17, deleted = true)
        fixture.join(17, CURRENT_COHORT)
        INELIGIBLE.keys.forEach { fixture.insertSetting(memberId = it, cohortId = CURRENT_COHORT, open = true, lines = 1) }
    }

    /** 영구 삭제 서비스가 실행하는 저장소 호출 그대로: 회원 행을 잠근 뒤 회원과 딸린 행을 지운다. */
    private fun purge(memberId: Long) {
        check(members.lockApprovalTargets(listOf(memberId)).isNotEmpty())
        members.hardDeleteById(MemberId(memberId))
    }

    /** [block] 을 한 연결(READ_COMMITTED 트랜잭션)에서 실행하고, 그동안 그 연결이 실행한 SELECT 문 수와 결과를 돌려준다. */
    private fun <T> countingSelects(block: () -> T): Pair<Int, T> =
        readCommitted().execute {
            val before = sessionSelectCount()
            val result = block()
            (sessionSelectCount() - before) to result
        }!!

    /** SHOW 문은 Com_select 를 올리지 않으므로 세는 행위가 값을 바꾸지 않는다. */
    private fun sessionSelectCount(): Int = jdbc.queryForMap("show session status like 'Com_select'").getValue("Value").toString().toInt()

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun insertTime(
        settingId: Long,
        mask: Int,
        start: Int,
        end: Int,
    ) {
        jdbc.update(
            "insert into coffee_chat_available_times " +
                "(coffee_chat_setting_id, sort_order, days_of_week_mask, start_minute, end_minute, created_at) " +
                "values (?, 0, ?, ?, ?, now(6))",
            settingId,
            mask,
            start,
            end,
        )
    }

    private fun isOpenInDb(
        memberId: Long,
        cohortId: Long,
    ): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "select is_open from coffee_chat_settings where member_id = ? and cohort_id = ?",
                Boolean::class.java,
                memberId,
                cohortId,
            ),
        )

    private fun assertRejected(
        constraint: String,
        statement: () -> Unit,
    ) {
        assertThatThrownBy { statement() }
            .describedAs(constraint)
            .isInstanceOf(DataAccessException::class.java)
            .hasStackTraceContaining(constraint)
    }

    private fun assertCode(
        expected: ExceptionCode,
        description: String = expected.getCode(),
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .describedAs(description)
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).describedAs(description).isEqualTo(expected) }
    }

    companion object {
        private val ELIGIBLE = listOf(1L, 2L, 3L)
        private val INELIGIBLE =
            linkedMapOf(
                11L to "이전 기수에만 소속",
                12L to "가입 승인 대기",
                13L to "역할 미배정",
                14L to "활동 정지",
                15L to "활동 종료",
                16L to "탈퇴",
                17L to "소프트 삭제",
            )

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) = CoffeeChatSettingMySqlFixture.cleanUp(jdbc)

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
