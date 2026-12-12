package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperInviteServiceTest {
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val open = Instant.parse("2026-12-22T00:00:00Z")

    private fun service(
        now: Instant,
        conflictOnMemberIds: Set<Long> = emptySet(),
    ): Pair<RollingPaperInviteService, FakeMemberPort> {
        val port = FakeMemberPort(conflictOnMemberIds)
        val service =
            RollingPaperInviteService(
                currentMemberResolver = CurrentRollingPaperMemberResolver(port),
                eventProperties =
                    RollingPaperEventProperties(
                        OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
                        OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
                    ),
                clock = MutableClock(now),
            )
        return service to port
    }

    @Test
    fun `OPEN 에 발급하면 참여자를 만들고 slug 를 돌려준다`() {
        val (service, port) = service(now = open)

        val slug = service.createMyInvite(RollingPaperPrincipal.Member(MemberId(1)))

        assertThat(slug).matches("^[a-z0-9]{16}$")
        assertThat(port.store).hasSize(1)
    }

    @Test
    fun `여러 번 발급해도 같은 slug 이고 참여자는 하나다`() {
        val (service, port) = service(now = open)

        val first = service.createMyInvite(RollingPaperPrincipal.Member(MemberId(1)))
        val second = service.createMyInvite(RollingPaperPrincipal.Member(MemberId(1)))

        assertThat(second).isEqualTo(first)
        assertThat(port.store).hasSize(1)
    }

    @Test
    fun `시작 전과 종료 후에는 발급할 수 없다`() {
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { service(now = start.minusNanos(1)).first.createMyInvite(RollingPaperPrincipal.Member(MemberId(1))) }
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { service(now = end).first.createMyInvite(RollingPaperPrincipal.Member(MemberId(1))) }
    }

    @Test
    fun `참여자 생성이 동시에 겹치면 409 충돌로 끝낸다`() {
        val (service, _) = service(now = open, conflictOnMemberIds = setOf(1L))
        assertCode(RollingPaperExceptionCode.PARTICIPANT_CONFLICT) { service.createMyInvite(RollingPaperPrincipal.Member(MemberId(1))) }
    }

    private fun assertCode(
        expected: RollingPaperExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(expected.code)
            }
    }

    private class FakeMemberPort(
        private val conflictOnMemberIds: Set<Long>,
    ) : RollingPaperMemberPersistencePort {
        override fun lockActiveExternalMember(id: core.domain.externalMember.vo.ExternalMemberId): Boolean = true

        val store = mutableListOf<RollingPaperMember>()
        private var seq = 0L

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember {
            if (rollingPaperMember.memberId?.value in conflictOnMemberIds) {
                throw DataIntegrityViolationException("uk_rolling_paper_members_member")
            }
            val saved =
                RollingPaperMember(
                    id = RollingPaperMemberId(++seq),
                    memberId = rollingPaperMember.memberId,
                    externalMemberId = rollingPaperMember.externalMemberId,
                    inviteSlug = rollingPaperMember.inviteSlug,
                    createdAt = rollingPaperMember.createdAt ?: Instant.now(),
                )
            store.add(saved)
            return saved
        }

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = store.firstOrNull { it.id == id }

        override fun findByMemberId(memberId: MemberId): RollingPaperMember? = store.firstOrNull { it.memberId == memberId }

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = store.firstOrNull { it.externalMemberId == externalMemberId }

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = store.firstOrNull { it.inviteSlug == inviteSlug }

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = store.filter { it.id in ids }
    }
}
