package core.it.coffeeChat.deeper

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperListResponse
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.cohort.application.exception.CohortExceptionCode
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.coffeeChat.deeper.port.outbound.CoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CORE
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_2
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_3
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.DEEPER
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.NEXT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.ORGANIZER
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_TEAM_5
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.SUNDAY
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.DayOfWeek

/**
 * 열어둔 디퍼 목록의 대상 조건·파트 순환 정렬·페이지와, 디퍼 상세의 신청 가능 여부를 실제 MySQL 에서 검증한다.
 * 명함과 커피챗 설정 테이블은 배포 SQL(db/pending)의 DDL 로 다시 만든 것이다.
 *
 * Fake 로는 볼 수 없는 것
 * - ROW_NUMBER 로 만든 파트 순환 순서가 페이지를 넘겨도 이어지고 중복·누락이 없는지
 * - 대상 조건(현재 기수 활동 회원·이번 기수 열림·명함 등록·본인 제외·QA 숨김)이 한 쿼리에서 함께 걸리는지
 * - 목록에 뜬 회원의 상세가 404 가 되지 않는지(목록과 상세가 같은 자격 기준을 쓰는지)
 * - 목록이 행 수와 무관하게 정해진 횟수의 쿼리만 쓰는지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatDeeperMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatDeeperMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatDeeperQueryService

    @Autowired lateinit var deepers: CoffeeChatDeeperPersistencePort

    @Autowired lateinit var eligibilityChecker: CoffeeChatRequestEligibilityChecker

    @Autowired lateinit var settingCommands: CoffeeChatSettingCommandService

    @Autowired lateinit var businessCards: BusinessCardQueryService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatDeeperMySqlFixture

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatDeeperMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
    }

    @Test
    fun `테스트 스키마의 명함과 커피챗 설정 테이블은 배포 DDL 의 유니크와 외래키를 갖는다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.TABLE_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('business_cards', 'business_card_interests', " +
                    "'coffee_chat_settings', 'coffee_chat_available_times') order by rc.TABLE_NAME",
            ).map { row -> listOf("TABLE_NAME", "REFERENCED_TABLE_NAME", "DELETE_RULE").map { row[it].toString() } }
        assertThat(foreignKeys).containsExactly(
            listOf("business_card_interests", "business_cards", "CASCADE"),
            listOf("business_cards", "members", "CASCADE"),
            listOf("coffee_chat_available_times", "coffee_chat_settings", "CASCADE"),
            listOf("coffee_chat_settings", "members", "CASCADE"),
        )

        // 목록 쿼리가 회원마다 명함과 설정을 찾을 때 쓰는 유니크 인덱스다.
        val uniqueIndexes =
            jdbc.queryForList(
                "select INDEX_NAME, group_concat(COLUMN_NAME order by SEQ_IN_INDEX) as index_columns " +
                    "from information_schema.STATISTICS where TABLE_SCHEMA = database() and NON_UNIQUE = 0 " +
                    "and INDEX_NAME in ('uq_business_cards_member', 'uk_coffee_chat_settings_member_cohort') " +
                    "group by INDEX_NAME order by INDEX_NAME",
            ).map { row -> row["INDEX_NAME"].toString() to row["index_columns"].toString() }
        assertThat(uniqueIndexes).containsExactly(
            "uk_coffee_chat_settings_member_cohort" to "member_id,cohort_id",
            "uq_business_cards_member" to "member_id",
        )
    }

    @Test
    fun `전체 조회는 디자인 iOS Android 웹 서버 순으로 한 명씩 번갈아 내고 소진된 파트는 건너뛴다`() {
        seedRotation()

        val response = list(VIEWER)

        // Android 는 처음부터 없고, iOS 는 한 바퀴, 웹은 두 바퀴, 디자인은 세 바퀴에서 소진된다.
        assertThat(response.deepers.map { it.memberId }).containsExactlyElementsOf(ROTATION)
        assertThat(response.deepers.map { it.part })
            .containsExactly(
                MemberPart.DESIGN,
                MemberPart.IOS,
                MemberPart.WEB,
                MemberPart.SERVER,
                MemberPart.DESIGN,
                MemberPart.WEB,
                MemberPart.SERVER,
                MemberPart.DESIGN,
                MemberPart.SERVER,
                MemberPart.SERVER,
            )
        assertThat(response.totalElements).isEqualTo(10)
        assertThat(response.hasNext).isFalse()
        // 파트별로 몰아 정렬한 순서도, 회원 ID 순서도 아니다.
        assertThat(ROTATION).isNotEqualTo(ROTATION.sorted())
    }

    @Test
    fun `페이지를 넘겨도 순환 순서가 이어지고 같은 데이터에서는 중복도 누락도 없다`() {
        seedRotation()

        (1..11).forEach { size ->
            val pages = generateSequence(1) { it + 1 }.map { list(VIEWER, page = it, size = size) }.takeWhile { it.deepers.isNotEmpty() }.toList()
            val ids = pages.flatMap { page -> page.deepers.map { it.memberId } }

            assertThat(ids).describedAs("size=$size").containsExactlyElementsOf(ROTATION)
            assertThat(pages.map { it.totalElements }).describedAs("size=$size").containsOnly(10L)
            assertThat(pages.dropLast(1).map { it.deepers.size }).describedAs("size=$size").allMatch { it == size }
            assertThat(pages.map { it.hasNext }).describedAs("size=$size")
                .containsExactlyElementsOf(pages.indices.map { it < pages.lastIndex })
        }

        // 파트 경계가 페이지 중간에 걸리는 크기: 한 바퀴(4명)보다 작은 3명씩.
        assertThat(ids(VIEWER, page = 1, size = 3)).containsExactly(8L, 5L, 3L)
        assertThat(ids(VIEWER, page = 2, size = 3)).containsExactly(2L, 20L, 40L)
        assertThat(ids(VIEWER, page = 3, size = 3)).containsExactly(9L, 31L, 17L)
        assertThat(ids(VIEWER, page = 4, size = 3)).containsExactly(25L)

        // 범위를 벗어난 페이지는 빈 목록이고 전체 수는 그대로다.
        val beyond = list(VIEWER, page = 5, size = 3)
        assertThat(beyond.deepers).isEmpty()
        assertThat(beyond.totalElements).isEqualTo(10)
        assertThat(beyond.hasNext).isFalse()
    }

    @Test
    fun `본인은 조건을 모두 갖춰도 목록과 전체 수에서 빠지고 다른 사람에게는 보인다`() {
        seedRotation()

        assertThat(ids(VIEWER)).doesNotContain(VIEWER)
        assertThat(list(VIEWER, part = MemberPart.SERVER).totalElements).isEqualTo(4)

        // 디자인 8번이 보면 8번이 빠지고 서버 1번이 들어온다. 파트 안 순서는 회원 ID 오름차순이다.
        val seenByDesigner = list(8)
        assertThat(seenByDesigner.deepers.map { it.memberId }).containsExactly(20L, 5L, 3L, 1L, 31L, 40L, 2L, 9L, 17L, 25L)
        assertThat(seenByDesigner.totalElements).isEqualTo(10)
    }

    @Test
    fun `단일 파트 필터는 그 파트만 회원 ID 순으로 주고 전체 수도 그 파트 인원이다`() {
        seedRotation()

        assertThat(ids(VIEWER, part = MemberPart.SERVER)).containsExactly(2L, 9L, 17L, 25L)
        assertThat(ids(VIEWER, part = MemberPart.DESIGN)).containsExactly(8L, 20L, 31L)
        assertThat(ids(VIEWER, part = MemberPart.WEB)).containsExactly(3L, 40L)
        assertThat(ids(VIEWER, part = MemberPart.IOS)).containsExactly(5L)

        // 인원이 없는 파트는 빈 배열과 0 이다.
        val android = list(VIEWER, part = MemberPart.ANDROID)
        assertThat(android.deepers).isEmpty()
        assertThat(android.totalElements).isZero()
        assertThat(android.hasNext).isFalse()

        // 파트 안에서도 페이지가 이어진다.
        val firstPage = list(VIEWER, part = MemberPart.SERVER, page = 1, size = 3)
        val secondPage = list(VIEWER, part = MemberPart.SERVER, page = 2, size = 3)
        assertThat(firstPage.deepers.map { it.memberId }).containsExactly(2L, 9L, 17L)
        assertThat(firstPage.totalElements).isEqualTo(4)
        assertThat(firstPage.hasNext).isTrue()
        assertThat(secondPage.deepers.map { it.memberId }).containsExactly(25L)
        assertThat(secondPage.hasNext).isFalse()
        assertThat(MemberPart.entries.sumOf { list(VIEWER, part = it).totalElements }).isEqualTo(list(VIEWER).totalElements)
    }

    @Test
    fun `파트가 없는 회원은 목록에서 빠지지 않고 다섯 파트의 순환이 모두 끝난 뒤에 회원 ID 순으로 붙는다`() {
        seedRotation()
        fixture.deeper(44, part = null, roleId = ORGANIZER)
        fixture.deeper(4, part = null)
        // 알 수 없는 파트 값도 응답에서는 미배정(null)이므로 같은 묶음에 둔다.
        fixture.deeper(6, part = "PM")
        val expected = ROTATION + listOf(4L, 6L, 44L)

        val response = list(VIEWER)

        // 미배정 회원은 순환에 끼지 않는다. 회원 ID 가 작아도 다섯 파트가 모두 끝난 뒤에 나온다.
        assertThat(response.deepers.map { it.memberId }).containsExactlyElementsOf(expected)
        assertThat(response.deepers.takeLast(3).map { it.part }).containsOnlyNulls()
        assertThat(response.deepers.dropLast(3).map { it.part }).doesNotContainNull()
        assertThat(response.totalElements).isEqualTo(13)
        // 파트 필터에는 잡히지 않는다.
        assertThat(MemberPart.entries.sumOf { list(VIEWER, part = it).totalElements }).isEqualTo(10)
        // 목록에 뜬 미배정 회원도 상세가 열린다.
        assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(4)).businessCard.part).isNull()

        // 어떤 크기로 넘겨도 같은 순서가 이어지고 중복도 누락도 없다.
        (1..14).forEach { size ->
            val pages = generateSequence(1) { it + 1 }.map { list(VIEWER, page = it, size = size) }.takeWhile { it.deepers.isNotEmpty() }.toList()
            assertThat(pages.flatMap { page -> page.deepers.map { it.memberId } }).describedAs("size=$size").containsExactlyElementsOf(expected)
            assertThat(pages.map { it.totalElements }).describedAs("size=$size").containsOnly(13L)
        }
        // 순환의 끝과 미배정 묶음의 경계가 페이지 한가운데에 걸리는 크기
        assertThat(ids(VIEWER, page = 3, size = 4)).containsExactly(17L, 25L, 4L, 6L)
        assertThat(ids(VIEWER, page = 4, size = 4)).containsExactly(44L)
        // 경계가 페이지 사이에 정확히 놓이는 크기
        assertThat(ids(VIEWER, page = 1, size = 10)).containsExactlyElementsOf(ROTATION)
        assertThat(ids(VIEWER, page = 2, size = 10)).containsExactly(4L, 6L, 44L)
        // 미배정 묶음 안에서 페이지가 갈리는 크기
        assertThat(ids(VIEWER, page = 1, size = 11)).containsExactlyElementsOf(ROTATION + 4L)
        assertThat(ids(VIEWER, page = 2, size = 11)).containsExactly(6L, 44L)
    }

    @Test
    fun `파트 이름과 대소문자가 다른 저장값은 명함과 같은 기준으로 미배정이다`() {
        seedRotation()
        // 정렬 규칙이 대소문자를 구분하지 않는 컬럼에서도 design 을 DESIGN 으로 잡지 않는다.
        fixture.deeper(50, part = "design")
        fixture.deeper(51, part = "Server")

        val response = list(VIEWER)

        // 디자인·서버의 순환에 끼지 않고 미배정 자리에 온다.
        assertThat(response.deepers.map { it.memberId }).containsExactlyElementsOf(ROTATION + listOf(50L, 51L))
        assertThat(response.deepers.takeLast(2).map { it.part }).containsOnlyNulls()
        assertThat(response.totalElements).isEqualTo(12)
        // 파트 필터에도 잡히지 않는다. 목록의 part 가 null 인 회원이 파트 필터 결과에 나오지 않는다.
        assertThat(ids(VIEWER, part = MemberPart.DESIGN)).containsExactly(8L, 20L, 31L)
        assertThat(list(VIEWER, part = MemberPart.DESIGN).totalElements).isEqualTo(3)
        assertThat(ids(VIEWER, part = MemberPart.SERVER)).containsExactly(2L, 9L, 17L, 25L)
        // 같은 회원의 명함도 part 를 null 로 준다.
        listOf(50L, 51L).forEach { memberId ->
            assertThat(businessCards.getBusinessCard(MemberId(VIEWER), MemberId(memberId)).part).describedAs("memberId=$memberId").isNull()
            assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(memberId)).businessCard.part).isNull()
        }
    }

    @Test
    fun `닫으면 목록에서 빠지고 다시 열면 같은 자리로 들어온다`() {
        seedRotation()

        // iOS 의 유일한 회원이 닫으면 iOS 차례는 건너뛴다.
        settingCommands.changeOpen(MemberId(5), false)
        assertThat(ids(VIEWER)).containsExactly(8L, 3L, 2L, 20L, 40L, 9L, 31L, 17L, 25L)
        assertThat(list(VIEWER).totalElements).isEqualTo(9)
        assertThat(list(VIEWER, part = MemberPart.IOS).totalElements).isZero()

        // 가능한 시간을 모두 지워 자동으로 닫힌 회원도 빠진다. 뒤 순번이 한 칸씩 당겨진다.
        settingCommands.replaceAvailableTimes(MemberId(8), emptyList(), isOpen = null)
        assertThat(ids(VIEWER)).containsExactly(20L, 3L, 2L, 31L, 40L, 9L, 17L, 25L)

        settingCommands.changeOpen(MemberId(5), true)
        settingCommands.replaceAvailableTimes(MemberId(8), listOf(TUESDAY_EVENING), isOpen = true)
        assertThat(ids(VIEWER)).containsExactlyElementsOf(ROTATION)
        assertThat(list(VIEWER).totalElements).isEqualTo(10)
    }

    @Test
    fun `명함 미등록이거나 닫았거나 현재 기수 활동 회원이 아니면 열린 설정이 남아 있어도 목록에 없다`() {
        fixture.deeper(VIEWER, part = "SERVER")
        fixture.deeper(120, part = "DESIGN")

        fixture.deeper(101, part = "DESIGN", card = false)
        fixture.deeper(102, part = "DESIGN", open = false)
        fixture.deeper(103, part = "DESIGN", open = null)
        excluded(104, activity = "SUSPENDED")
        excluded(105, activity = "ENDED")
        excluded(106, status = "WITHDRAWN")
        excluded(107, status = "PENDING")
        excluded(108, deleted = true)
        excluded(109, roleId = null)
        excluded(110, cohortId = PREVIOUS_COHORT)
        excluded(111, activity = null)
        excluded(112, status = "INACTIVE")
        // QA 계정은 자격은 있지만 사람이 보는 목록에서 숨긴다.
        fixture.member(113, part = "DESIGN", signupEmail = "qa113@DPM.test")
        fixture.join(113, CURRENT_COHORT)
        fixture.card(113)
        fixture.setting(113, CURRENT_COHORT, open = true)

        MemberPart.entries.map<MemberPart, MemberPart?> { it }.plus(null).forEach { part ->
            val response = list(VIEWER, part = part)
            val expected = if (part == null || part == MemberPart.DESIGN) listOf(120L) else emptyList()
            assertThat(response.deepers.map { it.memberId }).describedAs("part=$part").isEqualTo(expected)
            assertThat(response.totalElements).describedAs("part=$part").isEqualTo(expected.size.toLong())
        }

        // 목록에서 빠진 회원의 상세: 닫은 회원은 명함이 보이고 수신 닫힘, 명함 미등록·자격 없음은 명함 조회와 같은 404.
        listOf(102L, 103L).forEach { memberId ->
            val card = service.getDeeperCard(MemberId(VIEWER), MemberId(memberId))
            assertThat(card.requestEligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
            assertThat(card.availableTimes).isEmpty()
        }
        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND) { service.getDeeperCard(MemberId(VIEWER), MemberId(101)) }
        // 명함 없이 열려 있는 설정 행이 남은 회원에게는 회원 ID 로 직접 신청해도 판정이 막는다.
        assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(101)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        (104L..112L).plus(999L).forEach { memberId ->
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "memberId=$memberId") {
                service.getDeeperCard(MemberId(VIEWER), MemberId(memberId))
            }
            // 신청 생성이 쓸 판정은 열린 설정이 남아 있어도 자격 미충족으로 본다.
            assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(memberId)).blockReason)
                .describedAs("memberId=$memberId")
                .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        }
        // QA 숨김은 목록 표시용이다. 상세와 신청 가능 여부에는 걸지 않는다.
        assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(113)).requestEligibility.requestable).isTrue()
    }

    @Test
    fun `이전 기수에서 열어 둔 설정은 새 기수 목록에 나오지 않는다`() {
        seedRotation()
        // 두 기수에 모두 소속된 회원: 이전 기수에서만 열어 두었고 이번 기수에는 설정이 없다.
        fixture.member(60, part = "WEB")
        fixture.join(60, PREVIOUS_COHORT, activity = "ENDED", teamId = PREVIOUS_TEAM_5)
        fixture.join(60, CURRENT_COHORT)
        fixture.card(60)
        fixture.setting(60, PREVIOUS_COHORT, open = true)
        // 이번 기수에서는 닫았고 이전 기수 설정만 열려 있다.
        fixture.member(61, part = "WEB")
        fixture.join(61, PREVIOUS_COHORT, activity = "ENDED")
        fixture.join(61, CURRENT_COHORT)
        fixture.card(61)
        fixture.setting(61, PREVIOUS_COHORT, open = true)
        fixture.setting(61, CURRENT_COHORT, open = false)

        assertThat(ids(VIEWER)).containsExactlyElementsOf(ROTATION)
        listOf(60L, 61L).forEach { memberId ->
            assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(memberId)).blockReason)
                .isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
        }

        // 새 기수가 시작되면 19기에서 열어 둔 설정은 모두 반영되지 않는다.
        fixture.cohort(NEXT_COHORT, "20", active = false)
        listOf(VIEWER, 8L, 5L, 60L).forEach { fixture.join(it, NEXT_COHORT) }
        fixture.activateCohort(NEXT_COHORT)
        assertThat(list(VIEWER).deepers).isEmpty()
        assertThat(list(VIEWER).totalElements).isZero()

        // 새 기수에서 다시 열어야 노출된다. 새 기수에 소속되지 않은 19기 회원은 그대로 나오지 않는다.
        settingCommands.replaceAvailableTimes(MemberId(8), listOf(TUESDAY_EVENING), isOpen = true)
        assertThat(ids(VIEWER)).containsExactly(8L)

        // 19기의 설정은 지워지지 않았다.
        fixture.activateCohort(CURRENT_COHORT)
        assertThat(ids(VIEWER)).containsExactlyElementsOf(ROTATION)
    }

    @Test
    fun `목록의 팀은 현재 기수 팀이고 소속은 명함에 입력한 값 그대로다`() {
        fixture.deeper(VIEWER, part = "SERVER")
        // 이전 기수 팀 5, 현재 기수 팀 2
        fixture.member(8, part = "DESIGN", name = "가람")
        fixture.join(8, PREVIOUS_COHORT, activity = "ENDED", teamId = PREVIOUS_TEAM_5)
        fixture.join(8, CURRENT_COHORT, teamId = CURRENT_TEAM_2)
        fixture.card(8, affiliationType = "ENROLLED", affiliationName = "디프만대학교")
        fixture.setting(8, CURRENT_COHORT, open = true)
        // 팀 미배정 운영진, 소속을 입력하지 않은 명함
        fixture.member(5, part = "IOS", name = "나래")
        fixture.join(5, CURRENT_COHORT, roleId = ORGANIZER)
        fixture.card(5, affiliationType = null, affiliationName = null, interests = emptyList())
        fixture.setting(5, CURRENT_COHORT, open = true)
        // 소속 구분 없이 소속명만 입력한 코어
        fixture.deeper(3, part = "WEB", name = "다온", roleId = CORE, teamId = CURRENT_TEAM_3)
        jdbc.update("update business_cards set affiliation_type = null, affiliation_name = '프리랜서' where member_id = 3")

        val rows = list(VIEWER).deepers

        assertThat(rows.map { listOf(it.memberId, it.name, it.part, it.teamNumber, it.affiliationType, it.affiliationName) })
            .containsExactly(
                listOf(8L, "가람", MemberPart.DESIGN, 2, BusinessCardAffiliationType.ENROLLED, "디프만대학교"),
                listOf(5L, "나래", MemberPart.IOS, null, null, null),
                listOf(3L, "다온", MemberPart.WEB, 3, null, "프리랜서"),
            )
    }

    @Test
    fun `목록에 뜬 회원은 모두 상세가 열리고 신청할 수 있다`() {
        seedRotation()
        fixture.deeper(4, part = null)

        val listed = ids(VIEWER)

        assertThat(listed).hasSize(11)
        listed.forEach { memberId ->
            val card = service.getDeeperCard(MemberId(VIEWER), MemberId(memberId))
            assertThat(card.businessCard.memberId).isEqualTo(memberId)
            assertThat(card.businessCard).isEqualTo(businessCards.getBusinessCard(MemberId(VIEWER), MemberId(memberId)))
            assertThat(card.availableTimes).isNotEmpty()
            assertThat(card.requestEligibility.requestable).describedAs("memberId=$memberId").isTrue()
            assertThat(card.requestEligibility.blockReason).isNull()
            assertThat(card.requestEligibility.reapplyAvailableAt).isNull()
        }
    }

    @Test
    fun `디퍼 상세는 가능한 시간을 저장한 순서와 24시 표기로 주고 사유별로 신청 가능 여부를 판정한다`() {
        fixture.deeper(VIEWER, part = "SERVER", open = false)
        fixture.deeper(2, part = "DESIGN", teamId = CURRENT_TEAM_3)
        val settingId = jdbc.queryForObject("select coffee_chat_setting_id from coffee_chat_settings where member_id = 2", Long::class.java)!!
        fixture.availableTime(settingId, sortOrder = 1, daysMask = SUNDAY, startMinute = 23 * 60 + 30, endMinute = 24 * 60, memo = "늦은 밤")
        fixture.deeper(3, part = "WEB", open = false)

        // 내가 닫아 두었어도 열어 둔 상대에게는 신청할 수 있다.
        val open = service.getDeeperCard(MemberId(VIEWER), MemberId(2))
        assertThat(open.businessCard.teamNumber).isEqualTo(3)
        assertThat(open.businessCard.cohort).isEqualTo("19")
        assertThat(open.businessCard.interests).containsExactly("커피")
        assertThat(open.availableTimes.map { listOf(it.daysOfWeek, it.startTime, it.endTime, it.memo) })
            .containsExactly(
                listOf(listOf(DayOfWeek.MONDAY), "19:00", "21:00", null),
                listOf(listOf(DayOfWeek.SUNDAY), "23:30", "24:00", "늦은 밤"),
            )
        assertThat(open.requestEligibility.requestable).isTrue()
        assertThat(open.requestEligibility.blockReason).isNull()

        // 상대가 닫아 둠: 등록한 시간이 남아 있어도 보여 주지 않는다.
        val closed = service.getDeeperCard(MemberId(VIEWER), MemberId(3))
        assertThat(closed.businessCard.memberId).isEqualTo(3)
        assertThat(closed.availableTimes).isEmpty()
        assertThat(closed.requestEligibility.requestable).isFalse()
        assertThat(closed.requestEligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)

        // 본인
        val self = service.getDeeperCard(MemberId(2), MemberId(2))
        assertThat(self.availableTimes).hasSize(2)
        assertThat(self.requestEligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.SELF)

        // 상대가 다시 열면 바로 신청 가능으로 바뀐다.
        settingCommands.changeOpen(MemberId(3), true)
        assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(3)).requestEligibility.requestable).isTrue()
    }

    @Test
    fun `명함을 등록하지 않은 호출자도 목록과 상세를 볼 수 있고 신청 가능 여부만 명함 미등록 사유로 막힌다`() {
        seedRotation()
        val viewer = 50L
        fixture.deeper(viewer, part = "SERVER", card = false, open = null)
        fixture.deeper(51, part = "WEB", open = false)

        // 목록: 명함 있는 호출자가 보는 것과 같은 대상이 보인다(조회자 본인만 다르다).
        assertThat(ids(viewer)).containsExactlyInAnyOrderElementsOf(ROTATION + VIEWER)

        // 상세: 명함과 가능한 시간은 그대로 보이고 신청만 막힌다. 닫아 둔 상대의 화면에서도 같은 사유다.
        val open = service.getDeeperCard(MemberId(viewer), MemberId(8))
        assertThat(open.businessCard).isEqualTo(businessCards.getBusinessCard(MemberId(viewer), MemberId(8)))
        assertThat(open.availableTimes).isNotEmpty()
        assertThat(open.requestEligibility.requestable).isFalse()
        assertThat(open.requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
        assertThat(open.requestEligibility.reapplyAvailableAt).isNull()
        val closed = service.getDeeperCard(MemberId(viewer), MemberId(51))
        assertThat(closed.availableTimes).isEmpty()
        assertThat(closed.requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)

        // 신청 생성이 쓸 판정도 같은 사유다. 없는 상대에게도 신청자 쪽 사유가 먼저다.
        listOf(8L, 51L, 999L).forEach { target ->
            assertThat(eligibilityChecker.check(MemberId(viewer), MemberId(target)).blockReason)
                .describedAs("target=$target")
                .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
        }
        // 본인 명함 미리보기는 명함이 없으니 명함 조회와 같은 404 다.
        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND) { service.getDeeperCard(MemberId(viewer), MemberId(viewer)) }

        // 명함을 등록하면 바로 풀린다.
        fixture.card(viewer)
        assertThat(service.getDeeperCard(MemberId(viewer), MemberId(8)).requestEligibility.requestable).isTrue()
        assertThat(service.getDeeperCard(MemberId(viewer), MemberId(51)).requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
    }

    @Test
    fun `명함 없이 열려 있는 설정 행은 목록에 나오지 않고 신청 판정도 막으며 명함을 등록하면 함께 풀린다`() {
        // 명함 없이는 열 수 없게 되기 전에 만들어졌거나 직접 넣은 행: 현재 기수 활동 회원, 이번 기수 열림, 명함 없음.
        fixture.deeper(VIEWER, part = "SERVER")
        fixture.deeper(101, part = "DESIGN", card = false, open = true)
        assertThat(
            jdbc.queryForObject("select is_open from coffee_chat_settings where member_id = 101", Boolean::class.java),
        ).isTrue()

        assertThat(list(VIEWER).totalElements).isZero()
        assertThat(ids(VIEWER, part = MemberPart.DESIGN)).isEmpty()
        assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(101)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND) { service.getDeeperCard(MemberId(VIEWER), MemberId(101)) }
        // 그 회원이 신청자가 될 때도 명함이 없어 막힌다. 자기 커피챗이 열려 있는 것과는 무관하다.
        assertThat(eligibilityChecker.check(MemberId(101), MemberId(VIEWER)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)

        fixture.card(101)

        assertThat(ids(VIEWER)).containsExactly(101L)
        assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(101)).requestEligibility.requestable).isTrue()
        assertThat(eligibilityChecker.check(MemberId(101), MemberId(VIEWER)).isRequestable).isTrue()
    }

    @Test
    fun `명함을 비공개로 둔 회원은 열린 설정이 남아 있어도 목록과 전체 수에서 빠지고 상세와 신청 판정도 막힌다`() {
        fixture.deeper(VIEWER, part = "SERVER")
        fixture.deeper(120, part = "DESIGN")
        fixture.deeper(101, part = "DESIGN", card = false)
        fixture.card(101, isPublic = false)

        listOf(null, MemberPart.DESIGN).forEach { part ->
            val response = list(VIEWER, part = part)
            assertThat(response.deepers.map { it.memberId }).describedAs("part=$part").containsExactly(120L)
            assertThat(response.totalElements).describedAs("part=$part").isEqualTo(1)
        }
        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND) { service.getDeeperCard(MemberId(VIEWER), MemberId(101)) }
        assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(101)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        // 본인에게는 그대로 보인다.
        assertThat(service.getDeeperCard(MemberId(101), MemberId(101)).businessCard.memberId).isEqualTo(101L)

        jdbc.update("update business_cards set is_public = true where member_id = 101")
        assertThat(ids(VIEWER)).containsExactlyInAnyOrder(101L, 120L)
        assertThat(eligibilityChecker.check(MemberId(VIEWER), MemberId(101)).isRequestable).isTrue()
    }

    @Test
    fun `활성 기수가 없으면 번호가 가장 큰 기수에 자격과 열린 설정이 남아 있어도 목록과 상세와 판정 모두 COHORT-404-1 이다`() {
        seedRotation()
        assertThat(ids(VIEWER)).isEqualTo(ROTATION)
        // 기수 행은 둘 다 남기고 활성 기수만 없앤다. 회원의 19기 소속·역할·활동 상태·명함·열린 설정은 그대로다.
        jdbc.update("update cohorts set is_active = false")
        assertThat(deepers.findOpenDeepers(CohortId(CURRENT_COHORT), MemberId(VIEWER), null, 0, 100).totalCount).isEqualTo(10)

        assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "목록") { list(VIEWER) }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "파트 목록") { list(VIEWER, part = MemberPart.SERVER) }
        listOf(8L, VIEWER, 999L).forEach { target ->
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "상세 target=$target") {
                service.getDeeperCard(MemberId(VIEWER), MemberId(target))
            }
            assertCode(CohortExceptionCode.COHORT_NOT_FOUND, "판정 target=$target") {
                eligibilityChecker.check(MemberId(VIEWER), MemberId(target))
            }
        }

        // 활성 기수가 돌아오면 기존 동작 그대로다.
        fixture.activateCohort(CURRENT_COHORT)
        assertThat(ids(VIEWER)).isEqualTo(ROTATION)
        assertThat(service.getDeeperCard(MemberId(VIEWER), MemberId(8)).requestEligibility.requestable).isTrue()
    }

    @Test
    fun `호출자가 현재 기수 활동 회원이 아니면 목록과 상세 모두 MEMBER-404-04 다`() {
        seedRotation()
        // 권한 토큰은 발급 시점 기준이라, 그 뒤 활동이 정지된 회원이 호출할 수 있다.
        jdbc.update("update member_cohort_activities set status = 'SUSPENDED' where member_id = ?", VIEWER)
        fixture.member(70, part = "SERVER")
        fixture.join(70, PREVIOUS_COHORT, activity = "ENDED")

        listOf(VIEWER, 70L, 999L).forEach { caller ->
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "caller=$caller") { list(caller) }
            // 대상이 명함을 등록했든 아니든 호출자 자격이 먼저다.
            listOf(8L, 999L).forEach { target ->
                assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "caller=$caller") {
                    service.getDeeperCard(MemberId(caller), MemberId(target))
                }
            }
        }
    }

    @Test
    fun `목록 조회의 쿼리 수는 페이지에 담기는 행 수와 무관하다`() {
        seedRotation()
        val cohortId = CohortId(CURRENT_COHORT)
        val smallRepository = selectStatements { deepers.findOpenDeepers(cohortId, MemberId(VIEWER), null, 0, 100) }
        val smallService = selectStatements { list(VIEWER) }
        val smallPart = selectStatements { list(VIEWER, part = MemberPart.SERVER) }
        val smallCard = selectStatements { service.getDeeperCard(MemberId(VIEWER), MemberId(8)) }

        // 60명을 더 넣어 한 페이지에 70명이 담기게 한다.
        (1000L until 1060L).forEach { fixture.deeper(it, part = MemberPart.entries[(it % 5).toInt()].name, teamId = CURRENT_TEAM_2) }
        assertThat(list(VIEWER).deepers).hasSize(70)

        // 저장소는 전체 수 한 번, 페이지 한 번이다. 이름·파트·팀·소속을 행마다 따로 읽지 않는다.
        assertThat(smallRepository).isEqualTo(2)
        assertThat(selectStatements { deepers.findOpenDeepers(cohortId, MemberId(VIEWER), null, 0, 100) }).isEqualTo(2)
        assertThat(selectStatements { deepers.findOpenDeepers(cohortId, MemberId(VIEWER), MemberPart.SERVER, 0, 100) }).isEqualTo(2)
        // 대상이 없거나 범위를 벗어난 페이지는 전체 수만 읽는다.
        assertThat(selectStatements { deepers.findOpenDeepers(cohortId, MemberId(VIEWER), MemberPart.ANDROID, 500, 100) }).isEqualTo(1)
        // 서비스 전체(활성 기수 조회, 호출자 자격 확인 포함)도 행 수와 무관하다.
        assertThat(selectStatements { list(VIEWER) }).isEqualTo(smallService)
        assertThat(selectStatements { list(VIEWER, part = MemberPart.SERVER) }).isEqualTo(smallPart)
        // 디퍼 상세도 회원 수와 무관하다.
        assertThat(selectStatements { service.getDeeperCard(MemberId(VIEWER), MemberId(8)) }).isEqualTo(smallCard)
    }

    /** 디자인 3명, iOS 1명, Android 0명, 웹 2명, 서버 4명과 조회자(서버). 회원 ID 는 파트 순서와 무관하게 섞어 둔다. */
    private fun seedRotation() {
        fixture.deeper(VIEWER, part = "SERVER")
        listOf(31L, 8L, 20L).forEach { fixture.deeper(it, part = "DESIGN") }
        fixture.deeper(5, part = "IOS")
        listOf(40L, 3L).forEach { fixture.deeper(it, part = "WEB") }
        listOf(25L, 2L, 17L, 9L).forEach { fixture.deeper(it, part = "SERVER") }
    }

    /** 명함과 열린 설정은 갖췄지만 현재 기수 활동 회원 자격 가운데 하나가 빠진 회원. */
    private fun excluded(
        memberId: Long,
        status: String = "ACTIVE",
        deleted: Boolean = false,
        cohortId: Long = CURRENT_COHORT,
        roleId: Long? = DEEPER,
        activity: String? = "ACTIVE",
    ) {
        fixture.member(memberId, part = "DESIGN", status = status, deleted = deleted)
        fixture.join(memberId, cohortId, roleId = roleId, activity = activity)
        fixture.card(memberId)
        fixture.setting(memberId, CURRENT_COHORT, open = true)
    }

    private fun list(
        viewer: Long,
        part: MemberPart? = null,
        page: Int = 1,
        size: Int = 100,
    ): CoffeeChatDeeperListResponse = service.getOpenDeepers(MemberId(viewer), part, page, size)

    private fun ids(
        viewer: Long,
        part: MemberPart? = null,
        page: Int = 1,
        size: Int = 100,
    ): List<Long> = list(viewer, part, page, size).deepers.map { it.memberId }

    /**
     * [block] 이 실행한 SELECT 문 수. 한 트랜잭션은 연결 하나를 쓰므로 그 연결의 세션 상태값(Com_select) 차이로 센다.
     * JPA 와 jOOQ 가 같은 연결을 쓰기 때문에 둘 다 잡힌다. SHOW STATUS 자신은 Com_select 에 들어가지 않는다.
     */
    private fun selectStatements(block: () -> Unit): Long =
        TransactionTemplate(transactionManager).execute {
            val before = comSelect()
            block()
            comSelect() - before
        }!!

    private fun comSelect(): Long = jdbc.queryForObject("show session status like 'Com_select'") { rs, _ -> rs.getLong(2) }!!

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
        private const val VIEWER = 1L

        /** [seedRotation] 을 서버 파트 조회자가 전체로 볼 때의 순서. */
        private val ROTATION = listOf(8L, 5L, 3L, 2L, 20L, 40L, 9L, 31L, 17L, 25L)

        private val TUESDAY_EVENING =
            CoffeeChatAvailableTimeRequest(daysOfWeek = listOf(DayOfWeek.TUESDAY), startTime = "19:00", endTime = "21:00", memo = null)

        // 배포 DDL 로 다시 만드는 일은 클래스마다 한 번만 한다.
        private var deploymentTablesReady = false

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /**
         * 외래키가 걸린 테이블을 남겨 두지 않는다. 재생성이 성공했는지와 무관하게 항상 실행되므로,
         * 재생성 도중 실패해 일부만 만들어진 테이블도 자식 → 부모 순서로 치운다.
         */
        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) {
            deploymentTablesReady = false
            CoffeeChatDeeperMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
