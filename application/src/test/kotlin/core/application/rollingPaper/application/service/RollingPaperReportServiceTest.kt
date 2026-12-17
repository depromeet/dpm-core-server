package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.aggregate.RollingPaperReport
import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperReportConflictException
import core.domain.rollingPaper.port.outbound.RollingPaperReportPersistencePort
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import core.domain.rollingPaper.vo.RollingPaperReportId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 신고(07-3)를 Fake 포트 + 실제 서비스로 검증한다.
 * 참여자 id 기준: 보낸 참여자=10(member 2), 받는 참여자=11(member 3). 롤페는 PUBLIC(100)·PRIVATE(101) 두 장을 시드한다.
 */
class RollingPaperReportServiceTest {
    private val cohort = 19L
    private val senderMember = 2L
    private val receiverMember = 3L
    private val strangerMember = 9L

    @Test
    fun `받은 사람은 PUBLIC·PRIVATE 둘 다 신고할 수 있다`() {
        val f = fixture()

        f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ABUSE, null)
        f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 101, RollingPaperReportReason.ABUSE, null)

        assertThat(f.reports.store).hasSize(2)
        assertThat(f.reports.store.map { it.rollingPaperId.value }).containsExactlyInAnyOrder(100, 101)
        assertThat(f.reports.store).allMatch { it.reporterId == RollingPaperMemberId(11) }
    }

    @Test
    fun `제3자는 공개글을 신고할 수 있고 없던 참여자 행이 생긴다`() {
        val f = fixture()
        assertThat(f.members.findByMemberId(MemberId(strangerMember))).isNull()

        f.service.report(RollingPaperPrincipal.Member(MemberId(strangerMember)), 100, RollingPaperReportReason.SPAM, null)

        val stranger = f.members.findByMemberId(MemberId(strangerMember))
        assertThat(stranger).isNotNull()
        assertThat(f.reports.store).singleElement().satisfies({ assertThat(it.reporterId).isEqualTo(stranger!!.id) })
    }

    @Test
    fun `제3자가 비공개글을 신고하면 404 이고 참여자 행이 생기지 않는다`() {
        val f = fixture()

        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) {
            f.service.report(RollingPaperPrincipal.Member(MemberId(strangerMember)), 101, RollingPaperReportReason.ABUSE, null)
        }
        assertThat(f.members.findByMemberId(MemberId(strangerMember))).isNull()
        assertThat(f.reports.store).isEmpty()
    }

    @Test
    fun `보낸 사람은 본인 글을 신고할 수 없다 (403)`() {
        val f = fixture()
        assertCode(RollingPaperExceptionCode.REPORT_OWN_NOT_ALLOWED) {
            f.service.report(RollingPaperPrincipal.Member(MemberId(senderMember)), 100, RollingPaperReportReason.ABUSE, null)
        }
        assertThat(f.reports.store).isEmpty()
    }

    @Test
    fun `없는 글과 삭제된 글은 404 다`() {
        val f = fixture()
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) {
            f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 999_999, RollingPaperReportReason.ABUSE, null)
        }
        // 삭제된 글(102): findByIdOrNull 이 숨김을 제외해 null → 404
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) {
            f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 102, RollingPaperReportReason.ABUSE, null)
        }
    }

    @Test
    fun `같은 글을 다시 신고하면 409 다`() {
        val f = fixture()
        f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ABUSE, null)
        assertCode(RollingPaperExceptionCode.ALREADY_REPORTED) {
            f.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.SPAM, null)
        }
    }

    @Test
    fun `기타 사유는 detail 이 없거나 공백이거나 100자 초과면 400 이다`() {
        assertCode(RollingPaperExceptionCode.REPORT_REASON_INVALID) {
            fixture().service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, null)
        }
        assertCode(RollingPaperExceptionCode.REPORT_REASON_INVALID) {
            fixture().service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, "   ")
        }
        assertCode(RollingPaperExceptionCode.REPORT_REASON_INVALID) {
            fixture().service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, "가".repeat(101))
        }
        // 코드포인트 기준: 이모지 101개(=length 202)도 거절
        assertCode(RollingPaperExceptionCode.REPORT_REASON_INVALID) {
            fixture().service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, "🎄".repeat(101))
        }
    }

    @Test
    fun `기타 사유면 detail 을 trim 해 저장하고 기타가 아니면 detail 을 버린다`() {
        val etc = fixture()
        etc.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, "  욕설이 있어요  ")
        assertThat(etc.reports.store.single().detail).isEqualTo("욕설이 있어요")

        val notEtc = fixture()
        notEtc.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ABUSE, "버려질 상세")
        assertThat(notEtc.reports.store.single().detail).isNull()

        // 코드포인트 기준: 이모지 100개(=length 200)는 허용
        val emoji = fixture()
        emoji.service.report(RollingPaperPrincipal.Member(MemberId(receiverMember)), 100, RollingPaperReportReason.ETC, "🎄".repeat(100))
        assertThat(emoji.reports.store).hasSize(1)
    }

    // ----------------------------------------------------------------------------
    // fixture · fakes
    // ----------------------------------------------------------------------------

    private class Fixture(
        val service: RollingPaperReportService,
        val members: FakeMemberPort,
        val papers: FakePaperPort,
        val reports: FakeReportPort,
    )

    private fun fixture(): Fixture {
        val members = FakeMemberPort()
        val senderParticipant = members.seedMember(senderMember, "s1s1s1s1s1s1s1s1") // id=10
        val receiverParticipant = members.seedMember(receiverMember, "r1r1r1r1r1r1r1r1") // id=11

        val papers = FakePaperPort()
        papers.seed(paper(100, senderParticipant.id!!, receiverParticipant.id!!, RollingPaperVisibility.PUBLIC))
        papers.seed(paper(101, senderParticipant.id!!, receiverParticipant.id!!, RollingPaperVisibility.PRIVATE))
        papers.seed(paper(102, senderParticipant.id!!, receiverParticipant.id!!, RollingPaperVisibility.PUBLIC, deletedAt = Instant.now()))

        val reports = FakeReportPort()
        val service = RollingPaperReportService(papers, reports, CurrentRollingPaperMemberResolver(members))
        return Fixture(service, members, papers, reports)
    }

    private fun paper(
        id: Long,
        senderId: RollingPaperMemberId,
        receiverId: RollingPaperMemberId,
        visibility: RollingPaperVisibility,
        deletedAt: Instant? = null,
    ): RollingPaper =
        RollingPaper(
            id = RollingPaperId(id),
            senderId = senderId,
            receiverId = receiverId,
            cohortId = core.domain.cohort.vo.CohortId(cohort),
            stationery = RollingPaperStationery.HOLLY,
            visibility = visibility,
            content = "내용",
            requestKey = "key-$id",
            createdAt = Instant.now(),
            deletedAt = deletedAt,
        )

    private fun assertCode(
        expected: RollingPaperExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(expected.code)
            }
    }

    private class FakeMemberPort : RollingPaperMemberPersistencePort {
        override fun lockActiveExternalMember(id: core.domain.externalMember.vo.ExternalMemberId): Boolean = true

        val store = mutableListOf<RollingPaperMember>()
        private var seq = 9L // 첫 seedMember 가 id=10 이 되도록

        fun seedMember(
            memberId: Long,
            slug: String,
        ): RollingPaperMember = persist(RollingPaperMember.ofMember(MemberId(memberId), slug))

        private fun persist(m: RollingPaperMember): RollingPaperMember {
            val saved =
                RollingPaperMember(
                    id = RollingPaperMemberId(++seq),
                    memberId = m.memberId,
                    externalMemberId = m.externalMemberId,
                    inviteSlug = m.inviteSlug,
                    createdAt = m.createdAt ?: Instant.now(),
                )
            store.add(saved)
            return saved
        }

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember = persist(rollingPaperMember)

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = store.firstOrNull { it.id == id }

        override fun findByMemberId(memberId: MemberId): RollingPaperMember? = store.firstOrNull { it.memberId == memberId }

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = store.firstOrNull { it.externalMemberId == externalMemberId }

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = store.firstOrNull { it.inviteSlug == inviteSlug }

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = store.filter { it.id in ids }
    }

    private class FakePaperPort : RollingPaperPersistencePort {
        private val store = mutableListOf<RollingPaper>()

        fun seed(paper: RollingPaper) {
            store.add(paper)
        }

        override fun findByIdOrNull(id: Long): RollingPaper? = store.firstOrNull { it.id?.value == id && it.deletedAt == null }

        override fun findRepliedOriginIds(
            senderParticipantId: Long,
            originIds: Set<Long>,
        ): Set<Long> = throw NotImplementedError("신고 경로 미사용")

        override fun save(rollingPaper: RollingPaper): RollingPaper = throw NotImplementedError("신고 경로 미사용")

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = throw NotImplementedError("신고 경로 미사용")

        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = throw NotImplementedError("신고 경로 미사용")

        override fun findReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("신고 경로 미사용")

        override fun findSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("신고 경로 미사용")

        override fun countReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("신고 경로 미사용")

        override fun countSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("신고 경로 미사용")

        override fun countNewReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("신고 경로 미사용")
    }

    private class FakeReportPort : RollingPaperReportPersistencePort {
        val store = mutableListOf<RollingPaperReport>()
        private var seq = 0L

        override fun save(report: RollingPaperReport): RollingPaperReport {
            if (store.any { it.rollingPaperId == report.rollingPaperId && it.reporterId == report.reporterId }) {
                throw RollingPaperReportConflictException(RuntimeException("uk_rolling_paper_reports_paper_reporter"))
            }
            val saved =
                RollingPaperReport(
                    id = RollingPaperReportId(++seq),
                    rollingPaperId = report.rollingPaperId,
                    reporterId = report.reporterId,
                    reason = report.reason,
                    detail = report.detail,
                    createdAt = report.createdAt,
                )
            store.add(saved)
            return saved
        }
    }
}
