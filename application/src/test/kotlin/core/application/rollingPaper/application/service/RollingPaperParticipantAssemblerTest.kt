package core.application.rollingPaper.application.service

import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperMemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 사람 표시 규칙 5종(+ 팀 미배정 디퍼, 소프트삭제) 검증.
 * 디퍼 여부는 findDeeperTeamNumbers 의 containsKey 로 판단하므로 "팀 미배정 디퍼(값 null, 키 존재)"도 디퍼로 나와야 한다.
 */
class RollingPaperParticipantAssemblerTest {
    private val cohortId = CohortId(19)

    @Test
    fun `디퍼·비디퍼회원·외부인·탈퇴·소프트삭제·참여자없음·팀미배정디퍼를 규칙대로 조립한다`() {
        // p1 디퍼(팀3), p2 디퍼(팀 미배정), p3 비디퍼 회원(PENDING), p4 외부인,
        // p5 탈퇴 회원, p6 소프트삭제 회원, p7 외부인 삭제, p99 참여자 행 없음
        val participants =
            listOf(
                memberParticipant(1, 10),
                memberParticipant(2, 11),
                memberParticipant(3, 12),
                externalParticipant(4, 20),
                memberParticipant(5, 13),
                memberParticipant(6, 14),
                externalParticipant(7, 21),
            )
        val members =
            listOf(
                member(10, part = MemberPart.SERVER),
                member(11, part = null),
                member(12, status = MemberStatus.PENDING),
                member(13, status = MemberStatus.WITHDRAWN),
                member(14, deletedAt = java.time.Instant.now()),
            )
        val externals = listOf(external(20), external(21, deletedAt = java.time.Instant.now()))
        val deeperTeams = mapOf(10L to 3, 11L to null) // 디퍼 집합=10,11 / 11은 팀 미배정

        val assembler =
            RollingPaperParticipantAssembler(
                FakeMemberPort(participants),
                FakeMemberQuery(members),
                FakeExternalPort(externals),
                FakeRecipientPort(deeperTeams),
            )

        val result = assembler.assemble((1L..7L).map { RollingPaperMemberId(it) }.toSet() + RollingPaperMemberId(99), cohortId, 19)

        with(result.getValue(RollingPaperMemberId(1))) {
            assertThat(isDeeper).isTrue()
            assertThat(memberId).isEqualTo(10L)
            assertThat(teamNumber).isEqualTo(3)
            assertThat(part).isEqualTo(MemberPart.SERVER)
            assertThat(cohort).isEqualTo(19)
            assertThat(unknown).isFalse()
            assertThat(name).isEqualTo("회원10")
        }
        with(result.getValue(RollingPaperMemberId(2))) {
            assertThat(isDeeper).isTrue()
            assertThat(memberId).isEqualTo(11L)
            assertThat(teamNumber).isNull()
        }
        with(result.getValue(RollingPaperMemberId(3))) {
            assertThat(isDeeper).isFalse()
            assertThat(memberId).isNull()
            assertThat(name).isEqualTo("회원12")
            assertThat(teamNumber).isNull()
            assertThat(part).isNull()
            assertThat(unknown).isFalse()
        }
        with(result.getValue(RollingPaperMemberId(4))) {
            assertThat(isDeeper).isFalse()
            assertThat(memberId).isNull()
            assertThat(name).isEqualTo("외부20")
            assertThat(unknown).isFalse()
        }
        assertThat(result.getValue(RollingPaperMemberId(5)).unknown).isTrue() // 탈퇴
        assertThat(result.getValue(RollingPaperMemberId(5)).name).isNull()
        assertThat(result.getValue(RollingPaperMemberId(6)).unknown).isTrue() // 소프트삭제
        assertThat(result.getValue(RollingPaperMemberId(7)).unknown).isTrue() // 외부인 삭제
        assertThat(result.getValue(RollingPaperMemberId(99)).unknown).isTrue() // 참여자 행 없음
    }

    @Test
    fun `참여자 id 가 비면 빈 맵이다`() {
        val assembler =
            RollingPaperParticipantAssembler(
                FakeMemberPort(emptyList()),
                FakeMemberQuery(emptyList()),
                FakeExternalPort(emptyList()),
                FakeRecipientPort(emptyMap()),
            )
        assertThat(assembler.assemble(emptySet(), cohortId, 19)).isEmpty()
    }

    @Test
    fun `같은 디퍼를 참여자 경로와 회원 경로로 조립하면 결과가 같다`() {
        val assembler =
            RollingPaperParticipantAssembler(
                FakeMemberPort(listOf(memberParticipant(1, 10))),
                FakeMemberQuery(listOf(member(10, part = MemberPart.SERVER))),
                FakeExternalPort(emptyList()),
                FakeRecipientPort(mapOf(10L to 3)),
            )

        val viaParticipant = assembler.assemble(setOf(RollingPaperMemberId(1)), cohortId, 19).getValue(RollingPaperMemberId(1))
        val viaMember = assembler.assembleByMemberIds(setOf(10L), cohortId, 19).getValue(10L)

        assertThat(viaParticipant).isEqualTo(viaMember)
    }

    private fun memberParticipant(
        pid: Long,
        memberId: Long,
    ) = RollingPaperMember(id = RollingPaperMemberId(pid), memberId = MemberId(memberId), inviteSlug = "a".repeat(16))

    private fun externalParticipant(
        pid: Long,
        externalId: Long,
    ) = RollingPaperMember(id = RollingPaperMemberId(pid), externalMemberId = ExternalMemberId(externalId), inviteSlug = "b".repeat(16))

    private fun member(
        id: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: java.time.Instant? = null,
        part: MemberPart? = MemberPart.SERVER,
    ) = Member(id = MemberId(id), name = "회원$id", signupEmail = "m$id@x.io", part = part, status = status, deletedAt = deletedAt)

    private fun external(
        id: Long,
        deletedAt: java.time.Instant? = null,
    ) = ExternalMember(id = ExternalMemberId(id), provider = OAuthProvider.KAKAO, externalId = "ext$id", name = "외부$id", deletedAt = deletedAt)

    private class FakeMemberPort(
        private val participants: List<RollingPaperMember>,
    ) : RollingPaperMemberPersistencePort {
        override fun lockActiveExternalMember(id: core.domain.externalMember.vo.ExternalMemberId): Boolean = true

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = participants.filter { it.id in ids }

        override fun save(rollingPaperMember: RollingPaperMember) = throw NotImplementedError("미사용")

        override fun findById(id: RollingPaperMemberId) = throw NotImplementedError("미사용")

        override fun findByMemberId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId) = throw NotImplementedError("미사용")

        override fun findByInviteSlug(inviteSlug: String) = throw NotImplementedError("미사용")
    }

    private class FakeMemberQuery(
        private val members: List<Member>,
    ) : MemberQueryUseCase {
        override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = members.filter { it.id in memberIds }

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getAll() = throw NotImplementedError("미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("미사용")

        override fun getMemberById(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("미사용")
    }

    private class FakeExternalPort(
        private val externals: List<ExternalMember>,
    ) : ExternalMemberPersistencePort {
        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = externals.filter { it.id in ids }

        override fun save(externalMember: ExternalMember) = throw NotImplementedError("미사용")

        override fun findById(id: ExternalMemberId) = throw NotImplementedError("미사용")

        override fun findLockedByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ) = throw NotImplementedError("미사용")

        override fun findByIdForShare(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun hardDelete(id: ExternalMemberId): Unit = throw NotImplementedError("미사용")
    }

    private class FakeRecipientPort(
        private val deeperTeams: Map<Long, Int?>,
    ) : RollingPaperRecipientPersistencePort {
        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = deeperTeams.filterKeys { it in memberIds }

        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> = throw NotImplementedError("미사용")

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ) = throw NotImplementedError("미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ) = throw NotImplementedError("미사용")
    }
}
