package core.it.coffeeChat.home

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeCounterpartResponse
import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeResponse
import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestPlaceResponse
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.InboxNotificationFixtures
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.OPEN_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.REQUEST_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.RESPONSE_NEEDED
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.UPCOMING_APPOINTMENT
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.banner.ProbedMemberProfileCards
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_2
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_3
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_TEAM_5
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.FIRST_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SEED_OPEN_CHAT_URL
import core.persistence.coffeeChat.request.repository.CoffeeChatMyRequestRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 홈 요약을 실제 MySQL 에서 검증한다. 신청·회차 테이블은 배포 SQL 의 구조다. 이 기능은 스키마를 바꾸지 않는다.
 *
 * Fake 로는 볼 수 없는 것
 * - 신청 생성·수락·거절·철회, 열어두기 변경, 알림 기록으로 실제로 바뀐 행에서 카드가 바뀌는지
 * - 응답할 신청을 세는 SQL 의 응답자 조건(회차 테이블)과 응답 기한 경계, 약속 시작 시각 경계가 마이크로초까지 맞는지
 * - 홈의 예정 건수와 목록이 내 커피챗 예정 목록과 같은 조건·같은 순서인지
 * - 현재 기수의 설정·팀·배너만 읽는지, 활성 기수가 없을 때 기존 설정 조회·배너 조회와 같은 동작인지
 * - 약속·신청·알림이 늘어도 실행하는 SQL 수가 같은지, 응답할 신청을 기존 인덱스로 세는지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatHomeMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatHomeMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatHomeQueryService

    @Autowired lateinit var listService: CoffeeChatMyRequestQueryService

    @Autowired lateinit var bannerService: CoffeeChatBannerQueryService

    @Autowired lateinit var createService: CoffeeChatRequestCommandService

    @Autowired lateinit var responseService: CoffeeChatRequestResponseService

    @Autowired lateinit var settingService: CoffeeChatSettingCommandService

    @Autowired lateinit var settingQueryService: CoffeeChatSettingQueryService

    @Autowired lateinit var banners: CoffeeChatBannerPersistencePort

    @Autowired lateinit var inbox: InboxNotificationPersistencePort

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var recorder: SqlRecorder

    @Autowired lateinit var probedProfileCards: ProbedMemberProfileCards

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var dsl: DSLContext

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture

    private val me = MemberId(1)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatRequestMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        BANNER_TABLES.forEach { jdbc.execute("delete from $it") }
        fixture.reset()
        clock.now = NOW
        probedProfileCards.afterRead = null
        fixture.deeper(1)
        fixture.deepers.deeper(2, part = "DESIGN", teamId = CURRENT_TEAM_3)
        fixture.deepers.deeper(3, part = "WEB", teamId = CURRENT_TEAM_2)
        (4L..6L).forEach { fixture.deeper(it) }
        jdbc.update(
            "insert into images (image_id, owner_member_id, object_key, content_type, size_bytes, created_at) " +
                "values (?, 6, 'images/home-banner', 'image/png', 10, now(6))",
            IMAGE.value,
        )
    }

    // ---------- 카드 전환 ----------

    @Test
    fun `받은 신청을 수락한 직후 응답할 신청 카드에서 확정 약속 카드로 바뀐다`() {
        val requestId = createService.create(MemberId(2), body(receiverMemberId = 1)).response.requestId

        val before = home()
        assertThat(before.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(before.respondableRequestCount).isEqualTo(1)
        assertThat(before.respondableRequestId).isEqualTo(requestId)
        assertThat(before.upcomingAppointmentCount).isZero()
        assertThat(before.upcomingAppointments).isEmpty()
        // 신청이 도착했다는 알림이 알림함에 남았다.
        assertThat(before.hasUnreadNotification).isTrue()
        // 보낸 회원에게는 응답할 신청이 아니다.
        assertThat(home(MemberId(2)).cardType).isEqualTo(REQUEST_GUIDE)
        assertThat(home(MemberId(2)).respondableRequestCount).isZero()

        responseService.accept(me, CoffeeChatRequestId(requestId), CoffeeChatRequestAcceptRequest(MONDAY_19))

        val after = home()
        assertThat(after.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(after.respondableRequestCount).isZero()
        assertThat(after.respondableRequestId).isNull()
        assertThat(after.upcomingAppointmentCount).isEqualTo(1)
        val mine = after.upcomingAppointments.single()
        assertThat(mine.requestId).isEqualTo(requestId)
        assertThat(mine.confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        // 판정 시각은 한국 시간 12월 29일 12:00, 약속은 1월 4일 19:00 이다.
        assertThat(mine.dDay).isEqualTo(6)
        assertThat(mine.counterpart).isEqualTo(CoffeeChatHomeCounterpartResponse(2, "디퍼2", MemberPart.DESIGN, 3))
        assertThat(mine.place).isEqualTo(CoffeeChatRequestPlaceResponse(PLACE_NAME, PLACE_ADDRESS, PLACE_MAP_URL))
        assertThat(mine.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        // 신청한 회원의 홈도 같은 약속으로 바뀐다. 상대는 팀 배정이 없다.
        val theirs = home(MemberId(2))
        assertThat(theirs.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(theirs.upcomingAppointments.single().requestId).isEqualTo(requestId)
        assertThat(theirs.upcomingAppointments.single().counterpart)
            .isEqualTo(CoffeeChatHomeCounterpartResponse(1, "디퍼1", MemberPart.SERVER, null))
        assertThat(theirs.upcomingAppointments.single().openChatUrl).isEqualTo(OPEN_CHAT_URL)
    }

    @Test
    fun `약속 시작 시각이 된 순간 확정 약속 카드에서 다음 카드로 넘어가고 내 커피챗 예정 목록과 같은 시각에 바뀐다`() {
        // 마이크로초 자리가 0 이 아닌 시작 시각. 초 단위로 잘리면 경계가 어긋난다.
        val startAt = NOW.plus(Duration.ofHours(2)).plusNanos(123_456_000)
        val appointment = confirmed(2, 1, startAt)
        val respondable = pending(3, 1, NOW.minusSeconds(60))

        clock.now = startAt.minusNanos(1_000)
        val before = home()
        assertThat(before.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(before.upcomingAppointmentCount).isEqualTo(1)
        assertThat(before.upcomingAppointments.single().requestId).isEqualTo(appointment)
        assertThat(before.upcomingAppointments.single().confirmedStartAt).isEqualTo(startAt)
        assertThat(before.upcomingAppointments.single().dDay).isZero()
        assertThat(before.upcomingAppointments.single().openChatUrl).isEqualTo(SEED_OPEN_CHAT_URL)
        assertThat(before.respondableRequestCount).isEqualTo(1)
        assertThat(listService.getUpcomingAppointments(me, null, 20).totalCount).isEqualTo(1)

        clock.now = startAt
        val at = home()
        assertThat(at.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(at.upcomingAppointmentCount).isZero()
        assertThat(at.upcomingAppointments).isEmpty()
        assertThat(at.respondableRequestId).isEqualTo(respondable)
        assertThat(listService.getUpcomingAppointments(me, null, 20).totalCount).isZero()

        // 응답할 신청도 없어지면 열어두기에 따라 안내 카드가 나간다.
        responseService.withdraw(MemberId(3), CoffeeChatRequestId(respondable))
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)
        settingService.changeOpen(me, false)
        assertThat(home().cardType).isEqualTo(OPEN_GUIDE)
    }

    // ---------- 응답할 받은 신청 ----------

    @Test
    fun `거절과 철회와 기한 경과 직후 응답할 신청 수가 줄고 한 건이 남으면 그 신청 ID 가 나온다`() {
        val dueAt = NOW.plus(Duration.ofHours(1)).plusNanos(654_321_000)
        val toReject = pending(2, 1, NOW.minusSeconds(300))
        val toWithdraw = pending(3, 1, NOW.minusSeconds(200))
        val toExpire = pending(4, 1, requestedAt = dueAt.minus(Duration.ofDays(7)), responseDueAt = dueAt)
        // 내가 보낸 대기 신청과 이미 끝난 받은 신청은 처음부터 세지 않는다.
        pending(1, 5, NOW.minusSeconds(100))
        closed("REJECTED", 6, 1, NOW.minusSeconds(100))
        closed("EXPIRED", 5, 1, NOW.minusSeconds(100))

        val all = home()
        assertThat(all.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(all.respondableRequestCount).isEqualTo(3)
        assertThat(all.respondableRequestId).isNull()

        responseService.reject(
            me,
            CoffeeChatRequestId(toReject),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.SCHEDULE_MISMATCH, detail = null),
        )
        assertThat(home().respondableRequestCount).isEqualTo(2)
        assertThat(home().respondableRequestId).isNull()

        responseService.withdraw(MemberId(3), CoffeeChatRequestId(toWithdraw))
        assertThat(home().respondableRequestCount).isEqualTo(1)
        assertThat(home().respondableRequestId).isEqualTo(toExpire)

        // 기한 1마이크로초 전까지는 응답할 수 있고, 기한과 같은 시각부터는 저장된 상태가 대기여도 세지 않는다.
        clock.now = dueAt.minusNanos(1_000)
        assertThat(home().respondableRequestCount).isEqualTo(1)
        assertThat(home().cardType).isEqualTo(RESPONSE_NEEDED)
        clock.now = dueAt
        assertThat(fixture.requestRow(toExpire)["status"]).isEqualTo("PENDING")
        assertThat(home().respondableRequestCount).isZero()
        assertThat(home().respondableRequestId).isNull()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)
        // 신청함의 받은 신청 건수와 같은 경계다.
        assertThat(listService.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.RECEIVED, null, 20).counts.received).isZero()
    }

    @Test
    fun `응답할 회원은 받은 방향이 아니라 지금 회차의 응답자 행으로 가린다`() {
        // 내가 보낸 신청에 상대가 되제안해 2회차가 된 상태를 행으로 만든다. 지금 응답할 회원은 나다.
        val counterProposedToMe = pending(1, 2, NOW.minusSeconds(60))
        secondRound(counterProposedToMe, proposerId = 2, responderId = 1)
        // 내가 받은 신청에 내가 되제안했다. 지금 응답할 회원은 상대다.
        val counterProposedByMe = pending(3, 1, NOW.minusSeconds(50))
        secondRound(counterProposedByMe, proposerId = 1, responderId = 3)

        val home = home()

        assertThat(home.respondableRequestCount).isEqualTo(1)
        assertThat(home.respondableRequestId).isEqualTo(counterProposedToMe)
        assertThat(home.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(home(MemberId(3)).respondableRequestId).isEqualTo(counterProposedByMe)
        assertThat(home(MemberId(2)).respondableRequestCount).isZero()
    }

    // ---------- 열어두기 ----------

    @Test
    fun `열어두기를 끄고 켜면 홈의 값과 안내 카드가 따라 바뀐다`() {
        assertThat(home().isOpen).isTrue()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)

        settingService.changeOpen(me, false)
        assertThat(home().isOpen).isFalse()
        assertThat(home().cardType).isEqualTo(OPEN_GUIDE)

        settingService.changeOpen(me, true)
        assertThat(home().isOpen).isTrue()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)

        // 이번 기수에 설정을 저장한 적이 없으면 닫힘이다.
        fixture.deeper(7, open = null)
        assertThat(home(MemberId(7)).isOpen).isFalse()
        assertThat(home(MemberId(7)).cardType).isEqualTo(OPEN_GUIDE)
    }

    @Test
    fun `이전 기수의 설정은 현재 기수에 적용되지 않고 활성 기수가 바뀌면 그 기수의 설정을 읽는다`() {
        // 7: 이전 기수에서 열어 두었고 현재 기수에는 설정이 없다. 8: 이전 기수에서는 닫았고 현재 기수에서 열었다.
        fixture.deeper(7, open = null)
        fixture.deepers.join(7, PREVIOUS_COHORT)
        fixture.deepers.setting(7, PREVIOUS_COHORT, open = true)
        fixture.deeper(8, open = true)
        fixture.deepers.join(8, PREVIOUS_COHORT)
        fixture.deepers.setting(8, PREVIOUS_COHORT, open = false)

        assertThat(home(MemberId(7)).isOpen).isFalse()
        assertThat(home(MemberId(7)).cardType).isEqualTo(OPEN_GUIDE)
        assertThat(home(MemberId(8)).isOpen).isTrue()
        assertThat(home(MemberId(8)).cardType).isEqualTo(REQUEST_GUIDE)

        fixture.deepers.activateCohort(PREVIOUS_COHORT)

        assertThat(home(MemberId(7)).isOpen).isTrue()
        assertThat(home(MemberId(8)).isOpen).isFalse()
        // 그 기수에 소속되지 않은 회원은 설정이 열려 있어도 닫힘이다(커피챗 설정 조회의 기준).
        assertThat(home().isOpen).isFalse()
    }

    // ---------- 다른 회원의 값 ----------

    @Test
    fun `다른 회원의 약속과 신청과 알림과 설정은 내 홈에 섞이지 않는다`() {
        fixture.deeper(7, open = false)
        confirmed(2, 3, NOW.plus(Duration.ofDays(1)))
        pending(4, 2, NOW.minusSeconds(60))
        pending(5, 3, NOW.minusSeconds(50))
        unread(recipientId = 2, occurredAt = NOW.minusSeconds(10))

        val home = home(MemberId(7))

        assertThat(home)
            .isEqualTo(
                CoffeeChatHomeResponse(
                    cardType = OPEN_GUIDE,
                    upcomingAppointmentCount = 0,
                    upcomingAppointments = emptyList(),
                    respondableRequestCount = 0,
                    respondableRequestId = null,
                    isOpen = false,
                    hasUnreadNotification = false,
                    banners = emptyList(),
                ),
            )
        val other = home(MemberId(2))
        assertThat(other.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(other.upcomingAppointmentCount).isEqualTo(1)
        assertThat(other.respondableRequestCount).isEqualTo(1)
        assertThat(other.hasUnreadNotification).isTrue()
        assertThat(other.isOpen).isTrue()
    }

    @Test
    fun `미읽음 알림은 보관 기간 안의 읽지 않은 내 알림이 있을 때만 true 다`() {
        assertThat(home().hasUnreadNotification).isFalse()

        val occurredAt = NOW.minusSeconds(10)
        unread(recipientId = 1, occurredAt = occurredAt, type = TestInboxNotificationType.GATHERING_INVITED)
        assertThat(home().hasUnreadNotification).isTrue()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)

        // 보관 기간의 끝과 그 직후
        clock.now = occurredAt.plus(InboxNotification.RETENTION)
        assertThat(home().hasUnreadNotification).isTrue()
        clock.now = occurredAt.plus(InboxNotification.RETENTION).plusNanos(1_000)
        assertThat(home().hasUnreadNotification).isFalse()

        clock.now = NOW
        jdbc.update("update inbox_notifications set read_at = now(6) where recipient_member_id = 1")
        assertThat(home().hasUnreadNotification).isFalse()
    }

    // ---------- 다가오는 확정 약속 ----------

    @Test
    fun `홈의 예정 건수와 목록은 내 커피챗 예정 목록과 같고 다섯 건까지만 싣는다`() {
        // 시작 시각이 같은 약속과 마이크로초만 다른 약속을 섞고, 넣는 순서를 시작 시각 순서와 다르게 한다.
        val base = NOW.plus(Duration.ofDays(1)).plusNanos(500_000)
        val offsets = listOf(3_000L, 0L, 1_000L, 0L, 86_400_000_000_000L, 2_000L, 172_800_000_000_000L)
        offsets.forEachIndexed { index, nanos ->
            val other = 2L + (index % 5)
            if (index % 2 == 0) confirmed(1, other, base.plusNanos(nanos)) else confirmed(other, 1, base.plusNanos(nanos))
        }
        // 지난 약속, 대기 신청, 다른 회원끼리의 약속은 들어가지 않는다.
        confirmed(2, 1, NOW.minus(Duration.ofDays(1)))
        pending(3, 1, NOW.minusSeconds(60))
        confirmed(2, 3, base)
        val boundaries = offsets.map { base.plusNanos(it) }.distinct()

        (listOf(NOW) + boundaries.flatMap { listOf(it.minusNanos(1_000), it) }).forEach { at ->
            clock.now = at
            val home = home()
            val list = listService.getUpcomingAppointments(me, null, 20)
            assertThat(home.upcomingAppointmentCount).describedAs("판정 시각 %s", at).isEqualTo(list.totalCount)
            assertThat(home.upcomingAppointments.map { it.requestId })
                .describedAs("판정 시각 %s", at)
                .isEqualTo(list.appointments.take(5).map { it.requestId })
            assertThat(home.upcomingAppointments.map { it.confirmedStartAt })
                .describedAs("판정 시각 %s", at)
                .isEqualTo(list.appointments.take(5).map { it.confirmedStartAt })
        }
        clock.now = NOW
        val first = home()
        assertThat(first.upcomingAppointmentCount).isEqualTo(7)
        assertThat(first.upcomingAppointments).hasSize(5)
        assertThat(first.upcomingAppointments.map { it.dDay }).containsExactly(1, 1, 1, 1, 1)
        clock.now = boundaries.max()
        assertThat(home().upcomingAppointmentCount).isZero()
        assertThat(home().cardType).isEqualTo(RESPONSE_NEEDED)
    }

    @Test
    fun `상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 확정 약속은 남고 팀은 현재 기수 활동 회원의 것만 준다`() {
        val withWithdrawn = confirmed(2, 1, NOW.plus(Duration.ofDays(1)))
        val withInactive = confirmed(1, 3, NOW.plus(Duration.ofDays(2)))
        val withPreviousTeam = confirmed(4, 1, NOW.plus(Duration.ofDays(3)))
        fixture.markWithdrawn(2, NOW.minusSeconds(60))
        jdbc.update("update member_cohort_activities set status = 'ENDED' where member_id = 3")
        jdbc.update("delete from member_roles where member_id = 3")
        fixture.deepers.join(4, PREVIOUS_COHORT, teamId = PREVIOUS_TEAM_5)

        val home = home()

        assertThat(home.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(home.upcomingAppointmentCount).isEqualTo(3)
        assertThat(home.upcomingAppointments.map { it.requestId }).containsExactly(withWithdrawn, withInactive, withPreviousTeam)
        assertThat(home.upcomingAppointments.map { it.counterpart })
            .containsExactly(
                // 팀 배정 행이 남아 있어도 현재 기수 활동 회원이 아니면 팀은 주지 않는다. 이름·파트는 남는다.
                CoffeeChatHomeCounterpartResponse(2, "디퍼2", MemberPart.DESIGN, null),
                CoffeeChatHomeCounterpartResponse(3, "디퍼3", MemberPart.WEB, null),
                // 이전 기수의 팀은 주지 않는다.
                CoffeeChatHomeCounterpartResponse(4, "디퍼4", MemberPart.SERVER, null),
            )
        assertThat(home.upcomingAppointments.map { it.dDay }).containsExactly(1, 2, 3)
    }

    // ---------- 배너 ----------

    @Test
    fun `배너는 현재 기수의 노출 기간 안의 것만 표시 순서대로 세 개까지 싣고 카드 유형과 무관하다`() {
        val third = banner(displayOrder = 3)
        val first = banner(displayOrder = 1)
        val fourth = banner(displayOrder = 4)
        // 판정 시각에 시작하는 배너는 노출되고, 판정 시각에 끝나는 배너와 아직 시작하지 않은 배너는 빠진다.
        val startsNow = banner(displayOrder = 2, startAt = NOW)
        banner(displayOrder = 0, endAt = NOW)
        banner(displayOrder = 0, startAt = NOW.plusNanos(1_000))
        // 다른 기수의 배너
        banner(displayOrder = 0, cohortId = PREVIOUS_COHORT)

        val home = home()

        assertThat(home.banners.map { it.bannerId }).containsExactly(first, startsNow, third)
        assertThat(home.banners.map { it.bannerId }).doesNotContain(fourth)
        assertThat(home.banners).allSatisfy {
            assertThat(it.imageUrl).isNotBlank()
            assertThat(it.imageUrlExpiresAt).isAfter(NOW)
            assertThat(it.text).isEqualTo("홈 배너")
            assertThat(it.linkUrl).isEqualTo(LINK_URL)
        }
        // 홈 배너 조회와 같은 규칙이다.
        assertThat(home.banners.map { it.bannerId }).isEqualTo(bannerService.getVisibleBanners(me).map { it.id.value })
        assertThat(home.cardType).isEqualTo(REQUEST_GUIDE)

        // 판정 시각이 흐르면 같은 시각 기준으로 배너도 바뀐다.
        clock.now = NOW.plusNanos(1_000)
        assertThat(home().banners).hasSize(3)
        assertThat(home().banners.map { it.bannerId }).doesNotContain(third, fourth)

        // 현재 기수에 소속되지 않은 회원에게는 배너가 없다.
        fixture.deepers.member(9, part = "SERVER")
        fixture.deepers.join(9, PREVIOUS_COHORT)
        assertThat(home(MemberId(9)).banners).isEmpty()
        assertThat(home(MemberId(9)).cardType).isEqualTo(OPEN_GUIDE)
    }

    @Test
    fun `배너 자격을 확인한 직후 활동 정지와 새 배너 등록이 커밋돼도 홈에 새 배너를 싣지 않는다`() {
        val existing = banner(displayOrder = 1)
        // 홈은 열어두기 등 다른 조회에서도 같은 자격을 확인할 수 있다. 배너 조회의 확인은 그중 마지막이다.
        var checks = 0
        probedProfileCards.afterRead = { checks++ }
        assertThat(home().banners.map { it.bannerId }).containsExactly(existing)
        val bannerCheck = checks

        val otherTransaction =
            TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
        checks = 0
        var later = 0L
        probedProfileCards.afterRead = {
            checks++
            if (checks == bannerCheck) {
                otherTransaction.executeWithoutResult {
                    jdbc.update(
                        "update member_cohort_activities set status = 'SUSPENDED' where member_id = ? and cohort_id = ?",
                        me.value,
                        CURRENT_COHORT,
                    )
                    later = banner(displayOrder = 0)
                }
            }
        }
        val home = home()
        probedProfileCards.afterRead = null

        assertThat(later).isPositive()
        assertThat(home.banners.map { it.bannerId }).containsExactly(existing).doesNotContain(later)
        // 정지가 커밋된 뒤의 홈에는 배너가 없다. 활동 중인 다른 회원은 새 배너까지 본다.
        assertThat(home().banners).isEmpty()
        assertThat(home(MemberId(2)).banners.map { it.bannerId }).containsExactly(later, existing)
    }

    // ---------- 활성 기수가 없을 때 ----------

    @Test
    fun `활성 기수가 없으면 열어두기는 닫힘이고 배너는 싣지 않으며 약속 상대의 팀은 가장 최근 기수로 읽는다`() {
        confirmed(2, 1, NOW.plus(Duration.ofDays(1)))
        banner(displayOrder = 1)
        jdbc.update("update cohorts set is_active = false")

        val home = home()

        // 커피챗 설정 조회와 같다: 활성 기수가 없으면 이전 기수의 설정으로 넘어가지 않고 닫힘이다.
        assertThat(home.isOpen).isFalse()
        assertThat(settingQueryService.isOpen(me)).isFalse()
        // 이미 확정된 약속의 표시 정보인 상대 팀은 번호가 가장 큰 기수(19)의 것을 그대로 보여 준다.
        assertThat(home.upcomingAppointments.single().counterpart.teamNumber).isEqualTo(3)
        // 홈 배너 조회와 같다: 활성 기수가 없으면 빈 목록이다.
        assertThat(home.banners).isEmpty()
        assertThat(bannerService.getVisibleBanners(me)).isEmpty()
        assertThat(home.cardType).isEqualTo(UPCOMING_APPOINTMENT)
    }

    @Test
    fun `기수가 하나도 없고 약속도 없으면 홈은 닫힘으로 응답하고 설정 조회만 COHORT-404-1 이다`() {
        fixture.reset()
        listOf("teams", "roles", "cohorts").forEach { jdbc.execute("delete from $it") }
        fixture.deepers.member(1, part = "SERVER")

        val home = home()

        assertThat(home.isOpen).isFalse()
        assertThat(home.cardType).isEqualTo(OPEN_GUIDE)
        assertThat(home.upcomingAppointments).isEmpty()
        assertThat(home.banners).isEmpty()
        assertThatThrownBy { settingQueryService.getMySetting(me) }
            .isInstanceOfSatisfying(CohortNotFoundException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo("COHORT-404-1")
            }
    }

    // ---------- 조회 수와 인덱스 ----------

    @Test
    fun `홈 조회가 실행하는 SQL 수는 약속과 신청과 알림의 양과 무관하다`() {
        banner(displayOrder = 1)
        val empty = recorder.capture { assertThat(home().cardType).isEqualTo(REQUEST_GUIDE) }

        confirmed(2, 1, NOW.plus(Duration.ofDays(1)))
        pending(3, 1, NOW.minusSeconds(60))
        unread(recipientId = 1, occurredAt = NOW.minusSeconds(10))
        val small =
            recorder.capture {
                val home = home()
                assertThat(home.upcomingAppointments).hasSize(1)
                assertThat(home.respondableRequestCount).isEqualTo(1)
            }

        (2L..6L).forEach { other ->
            repeat(4) { n ->
                confirmed(other, 1, NOW.plus(Duration.ofDays(2 + other * 10 + n)))
                confirmed(1, other, NOW.plus(Duration.ofDays(3 + other * 10 + n)))
                confirmed(1, other, NOW.minus(Duration.ofDays(other * 10 + n)))
                pending(other, 1, NOW.minusSeconds(1_000 + other * 10 + n))
                pending(1, other, NOW.minusSeconds(2_000 + other * 10 + n))
                closed("REJECTED", other, 1, NOW.minusSeconds(3_000 + other * 10 + n))
                unread(recipientId = 1, occurredAt = NOW.minusSeconds(100 + other * 10 + n), dedupKey = "home-it:$other:$n")
            }
        }
        val large =
            recorder.capture {
                val home = home()
                assertThat(home.upcomingAppointmentCount).isEqualTo(41)
                assertThat(home.upcomingAppointments).hasSize(5)
                assertThat(home.respondableRequestCount).isEqualTo(21)
                assertThat(home.hasUnreadNotification).isTrue()
                assertThat(home.banners).hasSize(1)
            }

        assertThat(large.size).describedAs(large.joinToString("\n")).isEqualTo(small.size)
        // 스냅샷: 예정 건수 1 + 가까운 약속의 신청 ID 1 + 신청(회차 포함) 1 + 팀을 읽을 현재 기수 1 + 상대와 팀 1
        //         + 응답할 신청 1 + 열어두기(현재 기수 1, 설정 1) + 미읽음 알림 1 = 9
        // 배너: 활성 기수 1 + 기수 소속 1 + 노출 배너 1 + 배너마다 이미지 1 = 4
        assertThat(small.size).describedAs(small.joinToString("\n")).isEqualTo(13)
        // 다가오는 약속이 없으면 신청 ID·신청·현재 기수·상대 조회 네 번을 하지 않는다.
        assertThat(empty.size).describedAs(empty.joinToString("\n")).isEqualTo(9)
    }

    @Test
    fun `응답할 신청은 회원이 앞에 오는 기존 인덱스와 회차 유니크 키로 센다`() {
        // 다른 회원들의 신청이 많이 쌓인 상태에서 한 회원의 응답할 신청을 센다.
        val statuses = listOf("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        (0 until 300).forEach { n ->
            val requester = 2L + (n % 5)
            val receiver = 2L + ((n + 1 + n / 5) % 5)
            if (requester != receiver) {
                val status = statuses[n % statuses.size]
                fixture.request(
                    requesterId = requester,
                    receiverId = receiver,
                    status = status,
                    requestedAt = NOW.minusSeconds(10_000L + n),
                    confirmedStartAt = NOW.plusSeconds(n * 3_600L).takeIf { status == "CONFIRMED" },
                )
            }
        }
        val respondable = pending(3, 1, NOW.minusSeconds(50))
        pending(1, 2, NOW.minusSeconds(60))
        jdbc.execute("analyze table coffee_chat_requests")
        jdbc.execute("analyze table coffee_chat_request_rounds")
        val statements = mutableListOf<String>()
        val repository = CoffeeChatMyRequestRepository(capturing(statements))

        val result = repository.findRespondableRequests(me, NOW)

        assertThat(result.count).isEqualTo(1)
        assertThat(result.soleRequestId?.value).isEqualTo(respondable)
        val sql = statements.single()
        val plan = jdbc.queryForList("explain $sql")
        val requestRows = plan.filter { it["table"] == "coffee_chat_requests" }
        val roundRows = plan.filter { it["table"] == "coffee_chat_request_rounds" }
        assertThat(requestRows).describedAs("$sql\n$plan").isNotEmpty()
        requestRows.forEach { row ->
            assertThat(row["type"]?.toString()).describedAs("$sql\n$row").isNotIn("ALL", "index")
            assertThat(row["key"]?.toString()).describedAs("$sql\n$row").isIn(MEMBER_LEADING_INDEXES)
        }
        assertThat(roundRows).describedAs("$sql\n$plan").isNotEmpty()
        roundRows.forEach { row ->
            assertThat(row["type"]?.toString()).describedAs("$sql\n$row").isIn("eq_ref", "ref")
            assertThat(row["key"]?.toString()).describedAs("$sql\n$row").isNotNull()
        }
    }

    private fun home(memberId: MemberId = me): CoffeeChatHomeResponse = service.getHome(memberId)

    private fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant,
        responseDueAt: Instant = requestedAt.plus(Duration.ofDays(7)),
    ): Long = fixture.request(requesterId, receiverId, requestedAt = requestedAt, responseDueAt = responseDueAt)

    private fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
    ): Long =
        fixture.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = "CONFIRMED",
            requestedAt = startAt.minus(Duration.ofDays(5)),
            statusChangedAt = startAt.minus(Duration.ofDays(4)),
            confirmedStartAt = startAt,
        )

    /** 거절·만료로 저장된 신청. [changedAt] 은 그 상태가 된 시각이다. */
    private fun closed(
        status: String,
        requesterId: Long,
        receiverId: Long,
        changedAt: Instant,
    ): Long =
        fixture.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = changedAt.minus(Duration.ofDays(7)),
            statusChangedAt = changedAt,
        )

    /**
     * 대기 신청을 2회차로 만든다. 되제안 기능은 아직 없어 서비스로는 만들 수 없으므로 회차 행을 직접 넣는다.
     * 2회차의 제안자는 [proposerId], 응답자는 [responderId] 다.
     */
    private fun secondRound(
        requestId: Long,
        proposerId: Long,
        responderId: Long,
    ) {
        jdbc.update(
            "insert into coffee_chat_request_rounds (coffee_chat_request_id, round_no, proposer_member_id, " +
                "responder_member_id, first_proposed_at, second_proposed_at, response_due_at, created_at) " +
                "select coffee_chat_request_id, 2, ?, ?, first_proposed_at, second_proposed_at, response_due_at, created_at " +
                "from coffee_chat_request_rounds where coffee_chat_request_id = ? and round_no = 1",
            proposerId,
            responderId,
            requestId,
        )
        jdbc.update("update coffee_chat_requests set current_round_no = 2 where coffee_chat_request_id = ?", requestId)
    }

    /** [recipientId] 의 알림함에 읽지 않은 알림 한 건을 넣는다. 알림 저장은 진행 중인 트랜잭션 안에서만 된다. */
    private fun unread(
        recipientId: Long,
        occurredAt: Instant,
        dedupKey: String = "home-it:$recipientId:${occurredAt.toEpochMilli()}",
        type: TestInboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
    ) {
        TransactionTemplate(transactionManager).executeWithoutResult {
            inbox.insertIfAbsent(
                recipientIds = listOf(MemberId(recipientId)),
                draft = InboxNotificationFixtures.draft(type = type, occurredAt = occurredAt, dedupKey = dedupKey),
                createdAt = occurredAt,
            )
        }
    }

    /** 서비스의 권한 확인과 무관하게 넣어야 해서 포트로 직접 저장한다. 기본은 판정 시각 앞뒤 하루 동안 노출된다. */
    private fun banner(
        displayOrder: Int,
        startAt: Instant = NOW.minus(Duration.ofDays(1)),
        endAt: Instant = NOW.plus(Duration.ofDays(1)),
        cohortId: Long = CURRENT_COHORT,
    ): Long =
        banners
            .save(
                CoffeeChatBanner.create(
                    cohortId = CohortId(cohortId),
                    imageId = IMAGE,
                    text = "홈 배너",
                    linkUrl = LINK_URL,
                    startAt = startAt,
                    endAt = endAt,
                    displayOrder = displayOrder,
                    now = NOW,
                ),
            ).id!!
            .value

    /** 실행하는 SQL 을 값이 채워진 문자열로 [statements] 에 남기는 jOOQ 컨텍스트. 연결과 설정은 운영 빈과 같다. */
    private fun capturing(statements: MutableList<String>): DSLContext =
        DSL.using(
            dsl.configuration().derive(
                DefaultExecuteListenerProvider(
                    object : ExecuteListener {
                        override fun executeStart(ctx: ExecuteContext) {
                            statements += ctx.query()?.getSQL(ParamType.INLINED) ?: ctx.sql().orEmpty()
                        }
                    },
                ),
            ),
        )

    companion object {
        /** 2026-12-29(화) 12:00 KST. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val LINK_URL = "https://example.com/events/coffee-chat"
        private val IMAGE = ImageId(12L)

        /** Hibernate 가 만든 테이블이라 외래키가 없다. 행만 지운다. */
        private val BANNER_TABLES = listOf("coffee_chat_banners", "images")

        /** 신청 테이블에서 신청자 또는 받은 회원이 맨 앞 컬럼인 인덱스. 모두 이전 배포 SQL 이 만든 것이다. */
        private val MEMBER_LEADING_INDEXES =
            listOf(
                "uk_coffee_chat_requests_requester_request_key",
                "idx_coffee_chat_requests_requester_status_receiver",
                "idx_coffee_chat_requests_requester_confirmed_start",
                "idx_coffee_chat_requests_receiver_cohort_status",
                "idx_coffee_chat_requests_receiver_confirmed_start",
            )

        // 배포 DDL 로 다시 만드는 일은 클래스마다 한 번만 한다.
        private var deploymentTablesReady = false

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /** 외래키를 남겨 두지 않는다. 재생성이 성공했는지와 무관하게 항상 실행된다. */
        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) {
            deploymentTablesReady = false
            BANNER_TABLES.forEach { jdbc.execute("delete from $it") }
            CoffeeChatRequestMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
