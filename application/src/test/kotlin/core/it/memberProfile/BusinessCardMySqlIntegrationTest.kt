package core.it.memberProfile

import core.application.common.exception.BusinessException
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.support.DeploymentSqlSchema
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
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 명함 저장·조회를 실제 MySQL 에서 검증한다. Fake 로는 확인할 수 없는 것들이다.
 * 명함 테이블은 Hibernate 가 만든 것이 아니라 배포 SQL(db/pending)로 다시 만들어, 외래키까지 운영과 같은 구조에서 돈다.
 * - 회원당 1행 유니크와 관심사 순서·전체 교체, 컬럼 크기 경계
 * - 같은 회원의 동시 저장(최초·수정)이 오류 없이 한 명함으로 수렴하는지
 * - 조회 대상 기준이 프로필 카드와 같은지(현재 기수 활동 회원), 다기수 회원이 현재 기수 팀으로 보이는지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [BusinessCardMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class BusinessCardMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var commands: BusinessCardCommandService

    @Autowired lateinit var queries: BusinessCardQueryService

    @Autowired lateinit var cards: BusinessCardPersistencePort

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun fixture() {
        if (!deploymentSchemaReady) {
            // 재생성이 중간에 실패해도 남은 테이블을 치울 수 있게 정리용 연결을 먼저 등록한다.
            cleanupJdbc = jdbc
            DeploymentSqlSchema.recreate(jdbc, SQL_FILE, CARD_TABLES)
            deploymentSchemaReady = true
        }
        TABLES.forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values ($OLD, '18', false, 0, 0)")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values ($CURRENT, '19', true, 0, 0)")
        jdbc.update("insert into roles (role_id, name) values ($ROLE_DEEPER, 'DEEPER'), ($ROLE_ORGANIZER, 'ORGANIZER'), ($ROLE_CORE, 'CORE')")
        jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (1803, 5, $OLD, 0, 0)")
        jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (1903, 3, $CURRENT, 0, 0)")
        jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (1902, 2, $CURRENT, 0, 0)")

        // P-DEEPER: 현재 기수 디퍼
        member(DEEPER, "가람", "SERVER")
        activeIn(DEEPER, CURRENT, ROLE_DEEPER, teamId = 1903)
        // P-ORGANIZER: 현재 기수 운영진(팀 미배정)
        member(ORGANIZER, "나래", "DESIGN")
        activeIn(ORGANIZER, CURRENT, ROLE_ORGANIZER, teamId = null)
        // P-MULTI: 이전 기수(팀 5)와 현재 기수(팀 2)에 모두 소속
        member(MULTI, "다온", "WEB")
        joined(MULTI, OLD, ROLE_DEEPER, teamId = 1803, activity = "ENDED")
        activeIn(MULTI, CURRENT, ROLE_DEEPER, teamId = 1902)
        // P-GUEST-OLD: 이전 기수에만 소속
        member(GUEST_OLD, "라온", "IOS")
        joined(GUEST_OLD, OLD, ROLE_DEEPER, teamId = 1803, activity = "ENDED")
        // 현재 기수지만 활동 정지
        member(SUSPENDED, "마루", "ANDROID")
        joined(SUSPENDED, CURRENT, ROLE_DEEPER, teamId = 1903, activity = "SUSPENDED")
        // 현재 기수 코어
        member(CORE, "바다", "SERVER")
        activeIn(CORE, CURRENT, ROLE_CORE, teamId = null)
    }

    @Test
    fun `등록 전에는 미등록으로 조회되고 최초 저장·수정·비우기가 회원당 한 행으로 유지된다`() {
        val before = queries.getMyBusinessCard(MemberId(DEEPER))
        assertThat(before.registered).isFalse()
        assertThat(before.name).isEqualTo("가람")
        assertThat(before.cohort).isEqualTo("19")
        assertThat(before.teamNumber).isEqualTo(3)
        assertThat(before.part).isEqualTo(MemberPart.SERVER)
        assertThat(before.interests).isEmpty()
        assertThat(count("business_cards")).isZero()

        val created = save(DEEPER, BusinessCardAffiliationType.EMPLOYED, "디프만", "처음 소개", listOf("백엔드", "커피", "러닝"))
        assertThat(created.registered).isTrue()
        assertThat(queries.getMyBusinessCard(MemberId(DEEPER)).interests).containsExactly("백엔드", "커피", "러닝")
        val cardId = jdbc.queryForObject("select business_card_id from business_cards where member_id = ?", Long::class.java, DEEPER)
        val createdAt = timestamps(DEEPER)

        // 수정: 관심사 순서를 바꾸고 일부만 남긴다 → 전체 교체, 순서 유지
        val updated = save(DEEPER, BusinessCardAffiliationType.ENROLLED, "디프만대학교", "바꾼 소개", listOf("러닝", "독서", "백엔드", "여행"))
        assertThat(updated.interests).containsExactly("러닝", "독서", "백엔드", "여행")
        val reloaded = queries.getMyBusinessCard(MemberId(DEEPER))
        assertThat(reloaded.affiliationType).isEqualTo(BusinessCardAffiliationType.ENROLLED)
        assertThat(reloaded.affiliationName).isEqualTo("디프만대학교")
        assertThat(reloaded.introduction).isEqualTo("바꾼 소개")
        assertThat(reloaded.interests).containsExactly("러닝", "독서", "백엔드", "여행")
        assertThat(count("business_cards")).isOne()
        assertThat(jdbc.queryForObject("select business_card_id from business_cards where member_id = ?", Long::class.java, DEEPER))
            .isEqualTo(cardId)
        assertThat(interestRows(DEEPER)).containsExactly(0 to "러닝", 1 to "독서", 2 to "백엔드", 3 to "여행")
        assertThat(timestamps(DEEPER).first).isEqualTo(createdAt.first)

        // 모든 항목을 비워 저장해도 등록된 명함이다
        val emptied = save(DEEPER, null, null, null, emptyList())
        assertThat(emptied.registered).isTrue()
        val row = jdbc.queryForMap("select affiliation_type, affiliation_name, introduction from business_cards where member_id = ?", DEEPER)
        assertThat(row.values).containsOnlyNulls()
        assertThat(count("business_card_interests")).isZero()
        assertThat(count("business_cards")).isOne()
        val preview = cardOf(DEEPER)
        assertThat(preview.affiliationType).isNull()
        assertThat(preview.introduction).isNull()
        assertThat(preview.interests).isEmpty()
    }

    @Test
    fun `소개 300자·소속명과 관심사의 기술적 한도·대소문자만 다른 관심사가 컬럼에 그대로 저장된다`() {
        // 이모지는 4바이트 문자다. 코드포인트 300개가 VARCHAR(300) 에 들어가는지 확인한다.
        val introduction = "😀".repeat(BusinessCard.MAX_INTRODUCTION_LENGTH)
        val affiliationName = "가".repeat(BusinessCard.MAX_AFFILIATION_NAME_LENGTH)
        val longInterest = "나".repeat(BusinessCard.MAX_INTEREST_LENGTH)
        val interests = listOf("Kotlin", "kotlin", "café", "cafe", longInterest)

        save(DEEPER, BusinessCardAffiliationType.EMPLOYED, affiliationName, introduction, interests)

        val stored = cardOf(DEEPER)
        assertThat(stored.introduction).isEqualTo(introduction)
        assertThat(stored.affiliationName).isEqualTo(affiliationName)
        assertThat(stored.interests).containsExactlyElementsOf(interests)

        // 한도를 넘는 값은 DB 에 닿기 전에 400 으로 막힌다.
        assertCode("BUSINESS_CARD-400-02") { save(DEEPER, null, null, introduction + "😀", emptyList()) }
        assertThat(cardOf(DEEPER).introduction).isEqualTo(introduction)
    }

    @Test
    fun `관심사를 기술적 한도 개수만큼 저장하고 다시 교체할 수 있다`() {
        val first = (1..BusinessCard.MAX_INTEREST_COUNT).map { "관심사$it" }
        save(DEEPER, null, null, null, first)
        assertThat(queries.getMyBusinessCard(MemberId(DEEPER)).interests).containsExactlyElementsOf(first)

        val second = first.reversed()
        save(DEEPER, null, null, null, second)
        assertThat(queries.getMyBusinessCard(MemberId(DEEPER)).interests).containsExactlyElementsOf(second)
        assertThat(count("business_card_interests")).isEqualTo(BusinessCard.MAX_INTEREST_COUNT)
    }

    @Test
    fun `같은 회원의 최초 저장이 동시에 와도 모두 성공하고 명함은 하나만 남는다`() {
        val results = concurrently(CONCURRENCY) { index -> save(DEEPER, BusinessCardAffiliationType.EMPLOYED, "회사$index", "소개$index", interestsOf(index)) }

        assertAllSucceeded(results)
        assertSingleConsistentCard(DEEPER)
    }

    @Test
    fun `같은 회원의 수정이 동시에 와도 모두 성공하고 관심사가 섞이지 않는다`() {
        save(DEEPER, BusinessCardAffiliationType.EMPLOYED, "처음 회사", "처음 소개", listOf("처음1", "처음2", "처음3", "처음4", "처음5"))

        val results = concurrently(CONCURRENCY) { index -> save(DEEPER, BusinessCardAffiliationType.ENROLLED, "회사$index", "소개$index", interestsOf(index)) }

        assertAllSucceeded(results)
        assertSingleConsistentCard(DEEPER)
    }

    @Test
    fun `서로 다른 회원의 동시 저장은 각자 자기 명함만 만든다`() {
        val ids = listOf(DEEPER, ORGANIZER, MULTI, CORE)
        val results =
            concurrently(ids.size) { index ->
                save(ids[index], BusinessCardAffiliationType.EMPLOYED, "회사$index", "소개$index", interestsOf(index))
            }

        assertAllSucceeded(results)
        assertThat(count("business_cards")).isEqualTo(ids.size)
        ids.forEachIndexed { index, id ->
            val card = cardOf(id)
            assertThat(card.memberId).isEqualTo(id)
            assertThat(card.introduction).isEqualTo("소개$index")
            assertThat(card.interests).containsExactlyElementsOf(interestsOf(index))
        }
    }

    @Test
    fun `저장 트랜잭션이 먼저 읽은 뒤 다른 요청이 명함을 만들어도 중복 INSERT 없이 덮어쓴다`() {
        // 바깥 트랜잭션이 스냅샷을 잡는 격리 수준이어야 이 회귀가 의미가 있다. DB 기본값에 기대지 않고 명시한다.
        val tx =
            TransactionTemplate(transactionManager).apply {
                isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
            }
        val executor = Executors.newSingleThreadExecutor()
        try {
            tx.executeWithoutResult {
                // REPEATABLE READ 스냅샷을 먼저 확립한다(이 시점에는 명함이 없다).
                assertThat(jdbc.queryForObject("select count(*) from business_cards where member_id = ?", Long::class.java, DEEPER)).isZero()
                // 다른 커넥션의 요청이 먼저 명함을 만들고 커밋한다.
                executor.submit(Callable { save(DEEPER, BusinessCardAffiliationType.EMPLOYED, "먼저", "먼저 저장", listOf("먼저1", "먼저2")) })
                    .get(10, TimeUnit.SECONDS)
                // 이 트랜잭션의 스냅샷에는 방금 만든 명함이 보이지 않는다. 잠금 조회로 읽어 UPDATE 해야 한다.
                assertThat(jdbc.queryForObject("select count(*) from business_cards where member_id = ?", Long::class.java, DEEPER)).isZero()
                save(DEEPER, BusinessCardAffiliationType.ENROLLED, "나중", "나중 저장", listOf("나중1"))
            }
        } finally {
            executor.shutdown()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }

        assertThat(count("business_cards")).isOne()
        val card = cardOf(DEEPER)
        assertThat(card.affiliationName).isEqualTo("나중")
        assertThat(card.introduction).isEqualTo("나중 저장")
        assertThat(card.interests).containsExactly("나중1")
        assertThat(interestRows(DEEPER)).containsExactly(0 to "나중1")
    }

    @Test
    fun `다른 디퍼의 명함은 현재 기수 활동 회원끼리만 조회된다`() {
        listOf(DEEPER, ORGANIZER, CORE).forEach { save(it, BusinessCardAffiliationType.EMPLOYED, "회사$it", "소개$it", listOf("관심$it")) }
        member(WITHDRAWN, "사랑", "WEB", status = "WITHDRAWN")
        activeIn(WITHDRAWN, CURRENT, ROLE_DEEPER, teamId = 1903)
        member(DELETED, "아름", "WEB")
        activeIn(DELETED, CURRENT, ROLE_DEEPER, teamId = 1903)
        jdbc.update("update members set deleted_at = now(6) where member_id = ?", DELETED)
        // 조회 대상 기준 밖의 회원에게 명함 행이 남아 있어도 보이지 않아야 한다.
        listOf(GUEST_OLD, SUSPENDED, WITHDRAWN, DELETED).forEach { insertCardRow(it) }

        // 디퍼·운영진·코어의 명함은 조회된다(프로필 카드와 같은 기준).
        val organizer = cardOf(ORGANIZER, viewerId = MULTI)
        assertThat(organizer.name).isEqualTo("나래")
        assertThat(organizer.teamNumber).isNull()
        assertThat(organizer.part).isEqualTo(MemberPart.DESIGN)
        assertThat(organizer.introduction).isEqualTo("소개$ORGANIZER")
        assertThat(cardOf(CORE, viewerId = MULTI).name).isEqualTo("바다")
        assertThat(cardOf(DEEPER, viewerId = MULTI).interests).containsExactly("관심$DEEPER")

        // 이전 기수만 소속·활동 정지·탈퇴·삭제·없는 회원은 MEMBER-404-04
        listOf(GUEST_OLD, SUSPENDED, WITHDRAWN, DELETED, 9_999_999L).forEach { id ->
            assertCode("MEMBER-404-04") { cardOf(id, viewerId = MULTI) }
        }
        // 대상이지만 명함 미등록이면 BUSINESS_CARD-404-01
        assertCode("BUSINESS_CARD-404-01") { cardOf(MULTI, viewerId = DEEPER) }
    }

    @Test
    fun `현재 기수 활동 회원이 아니면 내 명함을 저장·조회할 수 없고 행도 생기지 않는다`() {
        listOf(GUEST_OLD, SUSPENDED).forEach { id ->
            assertCode("MEMBER-404-04") { save(id, BusinessCardAffiliationType.EMPLOYED, "회사", "소개", listOf("관심")) }
            assertCode("MEMBER-404-04") { queries.getMyBusinessCard(MemberId(id)) }
        }
        assertThat(count("business_cards")).isZero()
        assertThat(count("business_card_interests")).isZero()
    }

    @Test
    fun `다기수 회원의 명함은 현재 기수와 현재 기수 팀으로 내려간다`() {
        save(MULTI, BusinessCardAffiliationType.ENROLLED, "디프만대학교", "두 기수째입니다", listOf("웹"))

        val mine = queries.getMyBusinessCard(MemberId(MULTI))
        val seen = cardOf(MULTI)

        listOf(mine.cohort, seen.cohort).forEach { assertThat(it).isEqualTo("19") }
        // 이전 기수 팀(5)이 아니라 현재 기수 팀(2)
        listOf(mine.teamNumber, seen.teamNumber).forEach { assertThat(it).isEqualTo(2) }
        assertThat(seen.part).isEqualTo(MemberPart.WEB)
        assertThat(count("business_cards")).isOne()
    }

    @Test
    fun `명함에는 대상이 등록한 소셜 링크만 저장 순서대로 붙고 명함 저장은 회원 정보와 소셜 링크를 바꾸지 않는다`() {
        badge(ORGANIZER, "BEHANCE", "https://behance.net/narae")
        badge(ORGANIZER, "GENERAL", "https://narae.example.com")
        badge(DEEPER, "GITHUB", "https://github.com/garam")
        val membersBefore = jdbc.queryForList("select * from members order by member_id")
        val badgesBefore = jdbc.queryForList("select * from social_badges order by social_badge_id")

        save(ORGANIZER, BusinessCardAffiliationType.EMPLOYED, "디프만", "디자이너입니다", listOf("브랜딩"))
        save(CORE, null, null, null, emptyList())

        assertThat(cardOf(ORGANIZER).socialBadges.map { it.type to it.url })
            .containsExactly(
                SocialBadgeType.BEHANCE to "https://behance.net/narae",
                SocialBadgeType.GENERAL to "https://narae.example.com",
            )
        // 소셜 링크를 등록하지 않은 회원은 빈 리스트
        assertThat(cardOf(CORE).socialBadges).isEmpty()
        assertThat(jdbc.queryForList("select * from members order by member_id")).isEqualTo(membersBefore)
        assertThat(jdbc.queryForList("select * from social_badges order by social_badge_id")).isEqualTo(badgesBefore)
    }

    @Test
    fun `소속 구분과 소속명은 한쪽만 있어도 컬럼에 그대로 저장된다`() {
        save(DEEPER, null, "디프만", null, emptyList())
        assertThat(jdbc.queryForMap("select affiliation_type, affiliation_name from business_cards where member_id = ?", DEEPER))
            .containsEntry("affiliation_type", null)
            .containsEntry("affiliation_name", "디프만")

        save(DEEPER, BusinessCardAffiliationType.ENROLLED, null, null, emptyList())
        assertThat(jdbc.queryForMap("select affiliation_type, affiliation_name from business_cards where member_id = ?", DEEPER))
            .containsEntry("affiliation_type", "ENROLLED")
            .containsEntry("affiliation_name", null)
    }

    @Test
    fun `처음 저장하면 공개이고 비공개로 바꾼 값은 내용을 다시 저장해도 유지된다`() {
        save(DEEPER, null, null, "처음 소개", listOf("백엔드", "커피"))
        assertThat(isPublicRow(DEEPER)).isTrue()
        assertThat(cardOf(DEEPER, viewerId = ORGANIZER).introduction).isEqualTo("처음 소개")

        val changed = commands.changeMyVisibility(MemberId(DEEPER), isPublic = false)

        assertThat(changed.isPublic).isFalse()
        assertThat(changed.interests).containsExactly("백엔드", "커피")
        assertCode("BUSINESS_CARD-404-01") { cardOf(DEEPER, viewerId = ORGANIZER) }
        assertThat(cardOf(DEEPER).introduction).isEqualTo("처음 소개")

        save(DEEPER, null, null, "바꾼 소개", listOf("러닝"))
        assertThat(isPublicRow(DEEPER)).isFalse()
        assertCode("BUSINESS_CARD-404-01") { cardOf(DEEPER, viewerId = ORGANIZER) }

        commands.changeMyVisibility(MemberId(DEEPER), isPublic = true)
        assertThat(cardOf(DEEPER, viewerId = ORGANIZER).introduction).isEqualTo("바꾼 소개")
        assertCode("BUSINESS_CARD-404-01") { commands.changeMyVisibility(MemberId(CORE), isPublic = false) }
    }

    @Test
    fun `내용 저장과 비공개 전환이 동시에 와도 둘 다 반영된다`() {
        save(DEEPER, BusinessCardAffiliationType.EMPLOYED, "처음 회사", "처음 소개", listOf("처음"))

        val results =
            concurrently(CONCURRENCY) { index ->
                if (index == 0) {
                    commands.changeMyVisibility(MemberId(DEEPER), isPublic = false)
                } else {
                    save(DEEPER, BusinessCardAffiliationType.ENROLLED, "회사$index", "소개$index", interestsOf(index))
                }
            }

        assertAllSucceeded(results)
        assertThat(isPublicRow(DEEPER)).isFalse()
        assertSingleConsistentCard(DEEPER)
    }

    @Test
    fun `조회하는 회원도 지금 활성인 기수의 활동 회원이어야 다른 디퍼의 명함을 본다`() {
        save(DEEPER, null, null, "소개", emptyList())

        listOf(GUEST_OLD, SUSPENDED).forEach { viewer ->
            assertCode("MEMBER-404-04") { cardOf(DEEPER, viewerId = viewer) }
        }
        jdbc.update("update member_cohort_activities set status = 'ENDED' where member_id = ? and cohort_id = $CURRENT", MULTI)
        assertCode("MEMBER-404-04") { cardOf(DEEPER, viewerId = MULTI) }
        assertThat(cardOf(DEEPER, viewerId = ORGANIZER).introduction).isEqualTo("소개")
    }

    @Test
    fun `활성 기수가 없으면 활동 행이 남은 회원끼리도 명함을 볼 수 없고 본인 명함만 보인다`() {
        save(DEEPER, null, null, "소개", emptyList())
        jdbc.update("update cohorts set is_active = false")

        // 번호가 가장 큰 기수(19)로 넘어가면 두 회원 모두 활동 회원이라 보이게 된다.
        assertCode("COHORT-404-1") { cardOf(DEEPER, viewerId = ORGANIZER) }
        assertThat(cardOf(DEEPER).introduction).isEqualTo("소개")
        assertThat(queries.getMyBusinessCard(MemberId(DEEPER)).registered).isTrue()
    }

    private fun save(
        memberId: Long,
        affiliationType: BusinessCardAffiliationType?,
        affiliationName: String?,
        introduction: String?,
        interests: List<String>,
    ) = commands.saveMyBusinessCard(
        MemberId(memberId),
        BusinessCardSaveRequest(affiliationType, affiliationName, introduction, interests),
    )

    /** [viewerId] 가 보는 [memberId] 의 명함. 따로 주지 않으면 본인 미리보기다. */
    private fun cardOf(
        memberId: Long,
        viewerId: Long = memberId,
    ) = queries.getBusinessCard(MemberId(viewerId), MemberId(memberId))

    private fun isPublicRow(memberId: Long): Boolean = requireNotNull(jdbc.queryForObject("select is_public from business_cards where member_id = ?", Boolean::class.java, memberId))

    private fun interestsOf(index: Int): List<String> = (1..5).map { "요청$index-관심사$it" }

    private fun <T> concurrently(
        threads: Int,
        task: (Int) -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            val futures =
                (0 until threads).map { index ->
                    executor.submit(
                        Callable {
                            ready.countDown()
                            start.await()
                            task(index)
                        },
                    )
                }
            ready.await(10, TimeUnit.SECONDS)
            start.countDown()
            return futures.map { future -> runCatching { future.get(30, TimeUnit.SECONDS) } }
        } finally {
            executor.shutdown()
            executor.awaitTermination(30, TimeUnit.SECONDS)
        }
    }

    /** 실패를 성공 수로만 세지 않고 원인까지 본다(타임아웃·교착·유니크 충돌이 숨지 않게). */
    private fun assertAllSucceeded(results: List<Result<*>>) {
        val failures = results.mapNotNull { it.exceptionOrNull() }
        assertThat(failures.filterIsInstance<TimeoutException>()).isEmpty()
        assertThat(failures.map { it.cause ?: it }).isEmpty()
    }

    /** 명함은 한 행이고, 소속·소개·관심사가 모두 같은 한 요청의 것이며 순서가 0부터 이어진다. */
    private fun assertSingleConsistentCard(memberId: Long) {
        assertThat(count("business_cards")).isOne()
        val card = cardOf(memberId)
        val index = requireNotNull(card.introduction).removePrefix("소개").toInt()
        assertThat(card.affiliationName).isEqualTo("회사$index")
        assertThat(card.interests).containsExactlyElementsOf(interestsOf(index))
        assertThat(interestRows(memberId)).containsExactlyElementsOf(interestsOf(index).mapIndexed { order, name -> order to name })
        assertThat(count("business_card_interests")).isEqualTo(5)
    }

    private fun assertCode(
        code: String,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).isEqualTo(code) }
    }

    private fun count(table: String): Int = requireNotNull(jdbc.queryForObject("select count(*) from $table", Int::class.java))

    private fun interestRows(memberId: Long): List<Pair<Int, String>> =
        jdbc.query(
            "select i.display_order, i.name from business_card_interests i " +
                "join business_cards c on c.business_card_id = i.business_card_id " +
                "where c.member_id = ? order by i.display_order",
            { rs, _ -> rs.getInt(1) to rs.getString(2) },
            memberId,
        )

    private fun timestamps(memberId: Long): Pair<String, String> =
        requireNotNull(
            jdbc.queryForObject(
                "select created_at, updated_at from business_cards where member_id = ?",
                { rs, _ -> rs.getString(1) to rs.getString(2) },
                memberId,
            ),
        )

    private fun insertCardRow(memberId: Long) {
        jdbc.update(
            "insert into business_cards (member_id, introduction, is_public, created_at, updated_at) values (?, '남아 있는 명함', true, now(6), now(6))",
            memberId,
        )
    }

    private fun member(
        id: Long,
        name: String,
        part: String?,
        status: String = "ACTIVE",
    ) {
        jdbc.update(
            "insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, ?, ?, now(6))",
            id,
            name,
            "card$id@example.com",
            part,
            status,
        )
    }

    private fun activeIn(
        memberId: Long,
        cohortId: Long,
        roleId: Long,
        teamId: Long?,
    ) = joined(memberId, cohortId, roleId, teamId, activity = "ACTIVE")

    private fun joined(
        memberId: Long,
        cohortId: Long,
        roleId: Long,
        teamId: Long?,
        activity: String,
    ) {
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, cohortId)
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, ?, now(6))", memberId, roleId, cohortId)
        jdbc.update(
            "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
            memberId,
            cohortId,
            activity,
        )
        if (teamId != null) jdbc.update("insert into member_teams (member_id, team_id) values (?, ?)", memberId, teamId)
    }

    private fun badge(
        memberId: Long,
        type: String,
        url: String,
    ) {
        jdbc.update(
            "insert into social_badges (member_id, type, url, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
            memberId,
            type,
            url,
        )
    }

    companion object {
        private const val OLD = 18L
        private const val CURRENT = 19L
        private const val ROLE_DEEPER = 1L
        private const val ROLE_ORGANIZER = 2L
        private const val ROLE_CORE = 3L
        private const val DEEPER = 1L
        private const val ORGANIZER = 2L
        private const val MULTI = 3L
        private const val GUEST_OLD = 4L
        private const val SUSPENDED = 5L
        private const val CORE = 6L
        private const val WITHDRAWN = 7L
        private const val DELETED = 8L
        private const val CONCURRENCY = 8
        private const val SQL_FILE = "2612291100_create_business_cards.sql"
        private val CARD_TABLES = listOf("business_card_interests", "business_cards")

        // 배포 SQL 로 다시 만들기 직전에 채워진다. 클래스가 끝나면 이 연결로 테이블을 치운다.
        private var cleanupJdbc: JdbcTemplate? = null
        private var deploymentSchemaReady = false

        private val TABLES =
            listOf(
                "business_card_interests",
                "business_cards",
                "social_badges",
                "member_cohort_activities",
                "member_teams",
                "member_roles",
                "member_cohorts",
                "teams",
                "roles",
                "members",
                "cohorts",
            )

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /**
         * 외래키가 걸린 테이블을 남겨 두지 않는다. 뒤에 뜨는 다른 통합 테스트 컨텍스트는 Hibernate 가 스키마를 새로 만든다.
         * 재생성이 중간에 실패했어도 자식 → 부모 순서로 지운다.
         */
        @JvmStatic
        @AfterAll
        fun dropDeploymentTables() {
            cleanupJdbc?.let { jdbc -> CARD_TABLES.forEach { jdbc.execute("drop table if exists $it") } }
            cleanupJdbc = null
            deploymentSchemaReady = false
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
