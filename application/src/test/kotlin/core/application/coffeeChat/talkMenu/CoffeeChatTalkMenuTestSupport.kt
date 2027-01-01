package core.application.coffeeChat.talkMenu

import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuManagerVerifier
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.cohort.application.service.CohortQueryService
import core.application.member.application.service.MemberActivityService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.support.CoffeeChatRequestTestFixture
import core.domain.authorization.port.outbound.RolePersistencePort
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.port.outbound.MemberActivityPersistencePort
import core.domain.member.port.outbound.MemberCohortActivity
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.vo.MemberId
import core.domain.member.vo.MemberRoleAssignment
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant

/**
 * 인메모리 토크 메뉴 저장소. 운영 테이블과 같이 행을 지우지 않고, 한 기수의 같은 자리에 메뉴가 두 개 올라가면
 * 유니크 제약 위반으로 실패한다. [events] 에 쓰기 호출과 잠금 조회를 남겨 교체가 "모두 내린 뒤 올린다"는 순서를 지키는지,
 * 바뀐 것이 없는 요청이 아무것도 쓰지 않는지, 선택·해제가 메뉴 행을 잠근 뒤에만 기록을 바꾸는지 볼 수 있게 한다.
 */
class FakeCoffeeChatTalkMenuPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatTalkMenuPersistencePort {
    data class Row(
        val menu: CoffeeChatTalkMenu,
        val createdAt: Instant,
        val updatedAt: Instant,
    )

    private var sequence = 0L
    private val rows = linkedMapOf<Long, Row>()

    @Synchronized
    override fun findActiveByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu> =
        rows.values.map { it.menu }.filter { it.cohortId == cohortId && it.isActive }.sortedBy { it.displayOrder }

    @Synchronized
    override fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu> =
        rows.values.map { it.menu }.filter { it.cohortId == cohortId }.sortedBy { it.id.value }

    @Synchronized
    override fun lockById(id: CoffeeChatTalkMenuId): CoffeeChatTalkMenu? {
        events += "lockMenu:$id"
        return rows[id.value]?.menu
    }

    @Synchronized
    override fun retireAll(
        cohortId: CohortId,
        now: Instant,
    ) {
        events += "retireAll:$cohortId"
        rows.replaceAll { _, row ->
            if (row.menu.cohortId == cohortId && row.menu.isActive) {
                row.copy(menu = row.menu.at(null), updatedAt = now)
            } else {
                row
            }
        }
    }

    @Synchronized
    override fun place(
        id: CoffeeChatTalkMenuId,
        displayOrder: Int,
        now: Instant,
    ) {
        events += "place:$id@$displayOrder"
        val row = checkNotNull(rows[id.value]) { "없는 메뉴" }
        requireFreeSlot(row.menu.cohortId, displayOrder)
        rows[id.value] = row.copy(menu = row.menu.at(displayOrder), updatedAt = now)
    }

    @Synchronized
    override fun add(
        cohortId: CohortId,
        content: String,
        displayOrder: Int,
        now: Instant,
    ): CoffeeChatTalkMenu {
        events += "add:$content@$displayOrder"
        requireFreeSlot(cohortId, displayOrder)
        val menu = CoffeeChatTalkMenu(CoffeeChatTalkMenuId(++sequence), cohortId, content, displayOrder)
        rows[sequence] = Row(menu, createdAt = now, updatedAt = now)
        return menu
    }

    @Synchronized
    fun all(): List<CoffeeChatTalkMenu> = rows.values.map { it.menu }

    @Synchronized
    fun row(id: CoffeeChatTalkMenuId): Row = rows.getValue(id.value)

    private fun requireFreeSlot(
        cohortId: CohortId,
        displayOrder: Int,
    ) {
        check(rows.values.none { it.menu.cohortId == cohortId && it.menu.displayOrder == displayOrder }) {
            "같은 기수의 같은 자리에 이미 메뉴가 있다(유니크 제약 위반)"
        }
    }

    private fun CoffeeChatTalkMenu.at(displayOrder: Int?): CoffeeChatTalkMenu =
        CoffeeChatTalkMenu(id = id, cohortId = cohortId, content = content, displayOrder = displayOrder)
}

/**
 * 인메모리 선택 기록 저장소. (약속, 참여자, 메뉴)당 한 건만 남고 처음 고른 시각이 유지된다.
 * [events] 에 쓰기 호출을 남겨 회원 행 잠금 뒤에만 기록을 바꾸는지 볼 수 있게 한다.
 */
class FakeCoffeeChatTalkMenuSelectionPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatTalkMenuSelectionPersistencePort {
    data class Key(
        val requestId: Long,
        val memberId: Long,
        val menuId: Long,
    )

    private val rows = linkedMapOf<Key, Instant>()

    @Synchronized
    override fun findSelectedMenuIds(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
    ): Set<CoffeeChatTalkMenuId> =
        rows.keys
            .filter { it.requestId == requestId.value && it.memberId == memberId.value }
            .map { CoffeeChatTalkMenuId(it.menuId) }
            .toSet()

    @Synchronized
    override fun select(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
        now: Instant,
    ) {
        events += "select:$requestId:$memberId:$menuId"
        rows.putIfAbsent(Key(requestId.value, memberId.value, menuId.value), now)
    }

    @Synchronized
    override fun deselect(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
    ) {
        events += "deselect:$requestId:$memberId:$menuId"
        rows.remove(Key(requestId.value, memberId.value, menuId.value))
    }

    @Synchronized
    fun all(): Map<Key, Instant> = rows.toMap()
}

/** 활성 기수를 바꿀 수 있는 기수 조회 대역. 활성 기수가 없으면 실제 서비스처럼 [CohortNotFoundException] 을 던진다. */
class MutableActiveCohortQuery(
    @Volatile var active: CohortId?,
) : CohortQueryUseCase {
    override fun getActiveCohortId(): CohortId = active ?: throw CohortNotFoundException()

    override fun getActiveCohortValue(): String = getActiveCohortId().toString()

    override fun findActiveCohortId(): CohortId? = active
}

/**
 * 토크 메뉴 관리·조회·선택 서비스를 Fake 포트 위에 조립한다. 신청과 회원 행 잠금은 신청 테스트의 조립
 * ([CoffeeChatRequestTestFixture])을 그대로 쓴다. 회원의 기수 소속·역할 조회만 Mockito 포트이고,
 * 관리 권한 재확인은 실제 [CurrentCohortRoleResolver] 규칙을 탄다.
 *
 * 기수 잠금은 Mockito 포트라 아무 일도 하지 않는다. 실제 잠금·유니크 제약·외래키는 MySQL 통합 테스트에서 본다.
 */
class CoffeeChatTalkMenuTestFixture {
    val requests = CoffeeChatRequestTestFixture()
    val clock = requests.clock

    /** 회원 행 잠금, 신청 조회, 선택 기록 쓰기가 일어난 순서. */
    val events = requests.events
    val menus = FakeCoffeeChatTalkMenuPersistencePort(events)
    val selections = FakeCoffeeChatTalkMenuSelectionPersistencePort(events)
    val cohorts = MutableActiveCohortQuery(COHORT)

    private val memberCohorts: MemberCohortPersistencePort = mock(MemberCohortPersistencePort::class.java)
    private val memberRoles: MemberRolePersistencePort = mock(MemberRolePersistencePort::class.java)
    private val memberActivities: MemberActivityPersistencePort = mock(MemberActivityPersistencePort::class.java)
    private val roles: RolePersistencePort = mock(RolePersistencePort::class.java)
    private val managerVerifier =
        CoffeeChatTalkMenuManagerVerifier(
            CurrentCohortRoleResolver(
                mock(CohortQueryService::class.java),
                memberCohorts,
                memberRoles,
                memberActivities,
            ),
            memberRoles,
            memberCohorts,
            memberActivities,
            roles,
        )

    val commandService =
        CoffeeChatTalkMenuCommandService(
            coffeeChatTalkMenuPersistencePort = menus,
            memberActivityService =
                MemberActivityService(memberActivities, mock(MemberPersistencePort::class.java), cohorts),
            managerVerifier = managerVerifier,
            clock = clock,
        )
    val queryService =
        CoffeeChatTalkMenuQueryService(
            coffeeChatRequestPersistencePort = requests.requests,
            coffeeChatTalkMenuPersistencePort = menus,
            coffeeChatTalkMenuSelectionPersistencePort = selections,
            cohortQueryUseCase = cohorts,
            managerVerifier = managerVerifier,
        )
    val selectionService =
        CoffeeChatTalkMenuSelectionService(
            coffeeChatRequestPersistencePort = requests.requests,
            coffeeChatTalkMenuPersistencePort = menus,
            coffeeChatTalkMenuSelectionPersistencePort = selections,
            memberProfilePersistencePort = requests.members,
            clock = clock,
        )

    /** [cohortId] 기수에서 활동 중인 [role] 역할 회원으로 만든다. 역할별 권한은 운영 시드와 같은 방향이다. */
    fun stubRole(
        memberId: Long,
        cohortId: CohortId,
        role: RoleType,
        status: MemberActivityStatus = MemberActivityStatus.ACTIVE,
    ) {
        `when`(memberCohorts.findCohortIdsByMemberId(memberId)).thenReturn(listOf(cohortId.value))
        `when`(memberRoles.findActiveRoleAssignmentsByMemberId(memberId))
            .thenReturn(listOf(MemberRoleAssignment(role.code, cohortId)))
        `when`(memberActivities.find(memberId, cohortId.value))
            .thenReturn(MemberCohortActivity(memberId, cohortId.value, status))
        `when`(roles.findAllPermissionsByMemberIdAndRoleNames(MemberId(memberId), listOf(role.code)))
            .thenReturn(PERMISSIONS.getValue(role))
    }

    fun organizer(
        memberId: Long,
        cohortId: CohortId = COHORT,
    ): MemberId {
        stubRole(memberId, cohortId, RoleType.Organizer)
        return MemberId(memberId)
    }

    /** 서비스를 거치지 않고 [cohortId] 기수의 세트를 넣는다. 문구는 "[prefix]1" ~ "[prefix]9" 다. */
    fun seedMenus(
        cohortId: CohortId = COHORT,
        prefix: String = "메뉴",
    ): List<CoffeeChatTalkMenu> =
        (1..CoffeeChatTalkMenu.SET_SIZE).map { order -> menus.add(cohortId, "$prefix$order", order, clock.instant()) }

    /** 현재 기수 활동 회원 두 명과 그 둘의 신청을 [status] 상태로 넣고 신청 ID 를 돌려준다. */
    fun appointment(
        requesterId: Long = REQUESTER,
        receiverId: Long = RECEIVER,
        status: CoffeeChatRequestStatus = CoffeeChatRequestStatus.CONFIRMED,
        cohortId: CohortId = COHORT,
    ): CoffeeChatRequestId {
        listOf(requesterId, receiverId).forEach { id ->
            if (requests.members.profiles[id] == null) requests.deeper(id)
        }
        return requests.existingRequest(requesterId, receiverId, status = status, cohortId = cohortId).requireId()
    }

    companion object {
        val COHORT: CohortId = CoffeeChatRequestTestFixture.COHORT
        val PREVIOUS_COHORT: CohortId = CoffeeChatRequestTestFixture.PREVIOUS_COHORT
        const val REQUESTER = 1L
        const val RECEIVER = 2L
        const val STRANGER = 3L
        const val ORGANIZER = 90L

        private val PERMISSIONS =
            mapOf(
                RoleType.Organizer to listOf("read:member", "update:member", "update:attendance"),
                RoleType.Core to listOf("read:member", "update:member", "update:attendance"),
                RoleType.Deeper to listOf("read:member", "read:session"),
            )

        /** 디자인 시안의 메뉴 이름표 9개. */
        val DESIGN_CONTENTS =
            listOf("온 이유", "요즘 빠진 것", "첫 프로젝트", "파트 오해", "커피 FREE", "최근 본 작업", "협업 꿀팁", "커피 취향", "같이 해볼 것")
    }
}
