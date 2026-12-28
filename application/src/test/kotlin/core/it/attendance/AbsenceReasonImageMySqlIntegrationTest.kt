package core.it.attendance

import core.application.attendance.application.exception.AbsenceReasonImageAlreadyAttachedException
import core.application.attendance.application.exception.AbsenceReasonTooLongException
import core.application.attendance.application.exception.AttendanceExceptionCode
import core.application.attendance.application.exception.InvalidAbsenceReasonImageException
import core.application.attendance.application.service.AbsenceReasonCommandService
import core.application.attendance.application.service.AbsenceReasonQueryService
import core.application.attendance.application.service.AttendanceCommandService
import core.application.attendance.presentation.response.AbsenceReasonImageInfo
import core.application.attendance.presentation.response.AbsenceReasonReviewResponse
import core.application.attendance.presentation.response.LateAllowanceUsage
import core.application.attendance.presentation.response.SessionAbsenceReasonItem
import core.application.common.exception.BusinessException
import core.application.image.FakeImageStoragePort
import core.application.member.application.service.access.MemberAccessService
import core.application.support.MutableClock
import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.port.inbound.command.AbsenceReasonReviewCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportCreateCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportUpdateCommand
import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.inbound.command.AttendanceRecordCommand
import core.domain.attendance.port.inbound.command.AttendanceStatusUpdateCommand
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.image.aggregate.Image
import core.domain.image.enums.ImageContentType
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.event.AbsenceReasonReviewedEvent
import core.domain.notification.event.AbsenceReasonSubmittedEvent
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.session.aggregate.Session
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.AttendancePolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.BDDMockito.given
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit

/** 결석 사유서 첨부의 원자적 교체·UNIQUE 동시성·운영진 조회 범위를 MySQL 에서 검증한다. 실행 조건은 [AttendanceConcurrencyMySqlIntegrationTest] 와 같다. */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [AbsenceReasonImageMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class AbsenceReasonImageMySqlIntegrationTest {
    @Autowired lateinit var commandService: AbsenceReasonCommandService

    @Autowired lateinit var queryService: AbsenceReasonQueryService

    @Autowired lateinit var attendanceCommand: AttendanceCommandService

    @Autowired lateinit var memberRoles: MemberRolePersistencePort

    @Autowired lateinit var notifications: NotificationPersistencePort

    @Autowired lateinit var events: CommittedAbsenceReasonEvents

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var storage: FakeImageStoragePort

    @Autowired lateinit var cohortPort: CohortPersistencePort

    @Autowired lateinit var sessionPort: SessionPersistencePort

    @Autowired lateinit var attendancePort: AttendancePersistencePort

    @Autowired lateinit var imagePort: ImagePersistencePort

    @Autowired lateinit var jdbcTemplate: JdbcTemplate

    @Autowired lateinit var clock: MutableClock

    @MockitoBean lateinit var memberQueryUseCase: MemberQueryUseCase

    @MockitoBean lateinit var memberAccessService: MemberAccessService

    @Test
    fun `생략은 기존 첨부 유지, 값은 순서대로 교체하며 같은 이미지로 순서만 바꿀 수 있다`() {
        val member = newMember()
        val session = newSession()
        val (a, b) = List(2) { newImage(member) }

        submit(session, member, FAMILY_WEDDING, listOf(a, b))
        assertThat(myImageIds(session, member)).containsExactly(a.value, b.value)

        update(session, member, FAMILY_FUNERAL, imageIds = null)
        submit(session, member, MARRIAGE_MEETING, imageIds = null)
        assertThat(myImageIds(session, member)).containsExactly(a.value, b.value)

        update(session, member, CODING_TEST, listOf(b, a))
        assertThat(myImageIds(session, member)).containsExactly(b.value, a.value)

        update(session, member, BUSINESS_TRIP, listOf(a))
        assertThat(myImageIds(session, member)).containsExactly(a.value)
        assertThat(queryService.getMyAbsenceReason(session.id!!, member)!!.contents).isEqualTo(BUSINESS_TRIP)
    }

    @Test
    fun `증빙 없이 저장되는 제출과 수정은 400-07 이고 기존 기록을 바꾸지 않는다`() {
        val member = newMember()
        val session = newSession()

        listOf<() -> Unit>(
            { submit(session, member, CODING_TEST, null) },
            { submit(session, member, CODING_TEST, emptyList()) },
        ).forEach { action -> assertThatThrownBy { action() }.matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED) } }
        assertThat(reasonCount(member)).isZero()

        val image = newImage(member)
        submit(session, member, FAMILY_FUNERAL, listOf(image))
        review(session, member, false)
        val version = reviewVersion(session, member)

        listOf<() -> Unit>(
            { update(session, member, MARRIAGE_MEETING, emptyList()) },
            { submit(session, member, MARRIAGE_MEETING, emptyList()) },
        ).forEach { action -> assertThatThrownBy { action() }.matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED) } }
        assertThat(reasonStatus(session, member)).isEqualTo("REJECTED")
        assertThat(reviewVersion(session, member)).isEqualTo(version)
        assertThat(myImageIds(session, member)).containsExactly(image.value)
        assertThat(events.submissions.filter { it.memberId == member }).hasSize(1)
    }

    @Test
    fun `증빙 필수화 전 사유서는 조회와 심사가 되고 수정하려면 증빙을 붙여야 한다`() {
        val member = newMember()
        val session = newSession()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))
        insertLegacyReason(session, member, "예전 사유", "REJECTED")

        assertThat(queryService.getSessionAbsenceReasons(session.id!!).reasons.single { it.memberId == member.value }.imageIds).isEmpty()
        assertThat(myImageIds(session, member)).isEmpty()
        assertThatThrownBy { update(session, member, FAMILY_FUNERAL, null) }
            .matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED) }
        assertThatThrownBy { submit(session, member, MARRIAGE_MEETING, null) }
            .matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED) }
        assertThat(reasonStatus(session, member)).isEqualTo("REJECTED")

        val image = newImage(member)
        update(session, member, FAMILY_FUNERAL, listOf(image))
        assertThat(myImageIds(session, member)).containsExactly(image.value)

        val pendingLegacy = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = pendingLegacy, status = AttendanceStatus.ABSENT))
        insertLegacyReason(session, pendingLegacy, "예전 대기 사유", "PENDING")
        // 유형을 알 수 없는 자유 입력 사유서는 운영진이 유형을 골라야 승인된다.
        assertThatThrownBy { review(session, pendingLegacy, true) }
            .matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_TYPE_REQUIRED) }
        assertThat(reasonStatus(session, pendingLegacy)).isEqualTo("PENDING")
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, pendingLegacy, true, reasonType = AbsenceReasonType.FAMILY_WEDDING),
        )
        assertThat(attendanceStatus(session, pendingLegacy)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    @Test
    fun `같은 사유서에 내용이 같은 이미지를 다른 id 로 붙이면 400-08 이고 해시를 모르는 이미지는 비교하지 않는다`() {
        val member = newMember()
        val session = newSession()
        val hash = "a".repeat(64)
        val (same1, same2) = List(2) { newImage(member, contentSha256 = hash) }
        val other = newImage(member, contentSha256 = "b".repeat(64))
        val (legacy1, legacy2) = List(2) { newImage(member) }

        assertThatThrownBy { submit(session, member, CODING_TEST, listOf(same1, other, same2)) }
            .matches { it.hasCode(AttendanceExceptionCode.DUPLICATE_ABSENCE_REASON_IMAGE_CONTENT) }
        assertThat(reasonCount(member)).isZero()

        submit(session, member, BUSINESS_TRIP, listOf(same1, other, legacy1, legacy2))
        assertThat(myImageIds(session, member)).containsExactly(same1.value, other.value, legacy1.value, legacy2.value)
        assertThatThrownBy { update(session, member, FAMILY_WEDDING, listOf(same1, same2)) }
            .matches { it.hasCode(AttendanceExceptionCode.DUPLICATE_ABSENCE_REASON_IMAGE_CONTENT) }
        assertThat(myImageIds(session, member)).containsExactly(same1.value, other.value, legacy1.value, legacy2.value)

        // 같은 내용이라도 기존 첨부를 빼고 새 id 로 바꾸는 것은 중복이 아니며, 다른 신청에는 같은 내용을 붙일 수 있다
        update(session, member, FAMILY_FUNERAL, listOf(same2))
        assertThat(myImageIds(session, member)).containsExactly(same2.value)
        submitWithEvidence(newSession(), member, MARRIAGE_MEETING, contentSha256 = hash)
    }

    @Test
    fun `검토 대기 사유서에 같은 내용과 첨부를 다시 보내면 기록, 알림, 심사 버전이 바뀌지 않는다`() {
        val member = newMember()
        val session = newSession()
        val image = newImage(member)
        submit(session, member, FAMILY_WEDDING, listOf(image))
        val version = reviewVersion(session, member)

        submit(session, member, FAMILY_WEDDING, listOf(image))
        submit(session, member, FAMILY_WEDDING, null)
        update(session, member, FAMILY_WEDDING, listOf(image))
        val retries = runConcurrently(4) { submit(session, member, FAMILY_WEDDING, listOf(image)) }

        assertThat(retries).allMatch { it.isSuccess }
        assertThat(reviewVersion(session, member)).isEqualTo(version)
        assertThat(reasonCount(member)).isEqualTo(1)
        assertThat(events.submissions.filter { it.memberId == member }).hasSize(1)

        update(session, member, CODING_TEST, null)
        assertThat(reviewVersion(session, member)).isNotEqualTo(version)
        assertThat(events.submissions.filter { it.memberId == member }).hasSize(1)
    }

    @Test
    fun `남의 이미지, 없는 이미지, 잘못된 id, 중복, 50자 초과는 400 이고 아무것도 바꾸지 않는다`() {
        val member = newMember()
        val session = newSession()
        val mine = newImage(member)
        val others = newImage(newMember())
        submit(session, member, FAMILY_FUNERAL, listOf(mine))

        listOf(listOf(mine, others), listOf(mine, ImageId(Long.MAX_VALUE)), listOf(ImageId(0))).forEach { imageIds ->
            assertThatThrownBy { update(session, member, MARRIAGE_MEETING, imageIds) }
                .isInstanceOf(InvalidAbsenceReasonImageException::class.java)
        }
        assertThatThrownBy { update(session, member, MARRIAGE_MEETING, listOf(mine, mine)) }
            .isInstanceOf(InvalidAbsenceReasonImageException::class.java)
            .matches { (it as BusinessException).getCode() == AttendanceExceptionCode.DUPLICATE_ABSENCE_REASON_IMAGE }
        assertThatThrownBy { update(session, member, "가".repeat(51), null) }
            .isInstanceOf(AbsenceReasonTooLongException::class.java)

        val reason = queryService.getMyAbsenceReason(session.id!!, member)!!
        assertThat(reason.contents).isEqualTo(FAMILY_FUNERAL)
        assertThat(reason.imageIds).containsExactly(mine.value)
    }

    @Test
    fun `다른 사유서에 붙은 이미지는 409 이고 사유서 저장까지 롤백되며 해제나 삭제 후에는 다시 붙일 수 있다`() {
        val member = newMember()
        val (first, second) = List(2) { newSession() }
        val image = newImage(member)
        submit(first, member, FAMILY_WEDDING, listOf(image))
        val secondImage = newImage(member)
        submit(second, member, BUSINESS_TRIP, listOf(secondImage))

        // 사유서 내용을 저장한 뒤 첨부 단계에서 거절되므로 내용 변경도 롤백돼야 한다
        assertThatThrownBy { update(second, member, CODING_TEST, listOf(image)) }
            .isInstanceOf(AbsenceReasonImageAlreadyAttachedException::class.java)
        assertThat(queryService.getMyAbsenceReason(second.id!!, member)!!.contents).isEqualTo(BUSINESS_TRIP)
        // 기존 증빙이 하나도 사라지지 않아야 한다
        assertThat(myImageIds(second, member)).containsExactly(secondImage.value)
        assertThatThrownBy { submit(newSession(), member, FAMILY_FUNERAL, listOf(image)) }
            .isInstanceOf(AbsenceReasonImageAlreadyAttachedException::class.java)

        update(first, member, MARRIAGE_MEETING, listOf(newImage(member)))
        update(second, member, CODING_TEST, listOf(image))
        assertThat(myImageIds(second, member)).containsExactly(image.value)

        commandService.deleteAbsenceReason(second.id!!, member)
        assertThat(linkCount(image)).isZero()
        assertThat(imagePort.findById(image)).isNotNull()
        update(first, member, BUSINESS_TRIP, listOf(image))
        assertThat(myImageIds(first, member)).containsExactly(image.value)
    }

    @Test
    fun `다른 세션 사유서에 같은 이미지를 동시에 붙이면 하나만 성공하고 나머지는 409 다`() {
        repeat(5) {
            val member = newMember()
            val sessions = List(6) { newSession() }
            val (x, y) = List(2) { newImage(member) }

            val results =
                runConcurrently(sessions.size) { index ->
                    // 겹치는 이미지를 서로 다른 순서로 넣어도 교착 없이 UNIQUE 로 끝나야 한다
                    val imageIds = if (index % 2 == 0) listOf(x, y) else listOf(y, x)
                    submit(sessions[index], member, LABELS[index % LABELS.size], imageIds)
                }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.mapNotNull { it.exceptionOrNull() })
                .allMatch { it is AbsenceReasonImageAlreadyAttachedException }
            assertThat(linkCount(x)).isEqualTo(1)
            assertThat(linkCount(y)).isEqualTo(1)
            // 실패한 요청의 새 사유서는 남지 않는다
            assertThat(reasonCount(member)).isEqualTo(1)
        }
    }

    @Test
    fun `같은 세션 동시 제출은 세션 잠금으로 사유서 하나에 마지막 첨부만 남긴다`() {
        val member = newMember()
        val session = newSession()
        val images = List(4) { newImage(member) }

        val results =
            runConcurrently(4) { index ->
                submit(session, member, LABELS[index % LABELS.size], listOf(images[index], images[(index + 1) % 4]))
            }

        assertThat(results).allMatch { it.isSuccess }
        assertThat(reasonCount(member)).isEqualTo(1)
        assertThat(myImageIds(session, member)).hasSize(2)
    }

    @Test
    fun `승인은 기존 출석 경로로 인정결석을 남기고 첨부는 유지한다`() {
        val member = newMember()
        val session = newSession()
        val image = newImage(member)
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))
        submit(session, member, FAMILY_WEDDING, listOf(image))

        commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(session.id!!, member, approved = true))

        assertThat(attendancePort.findAttendanceBy(session.id!!.value, member.value)!!.status)
            .isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(myImageIds(session, member)).containsExactly(image.value)
    }

    @Test
    fun `제출은 출석을 그대로 두고 출석 행이 없으면 승인을 롤백한다`() {
        val session = newSession()
        AttendanceStatus.entries.forEach { status ->
            val member = newMember()
            attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = status))
            submitWithEvidence(session, member, FAMILY_WEDDING)
            assertThat(attendanceStatus(session, member)).isEqualTo(status)
            assertThat(queryService.getMyAbsenceReason(session.id!!, member)!!.status).isEqualTo("PENDING")
            assertThat(queryService.getSessionAbsenceReasons(session.id!!).reasons.single { it.memberId == member.value }.status)
                .isEqualTo("PENDING")
            commandService.deleteAbsenceReason(session.id!!, member)
            assertThat(attendanceStatus(session, member)).isEqualTo(status)
        }
        val noRow = newMember()
        submitWithEvidence(session, noRow, FAMILY_WEDDING)
        assertThatThrownBy { review(session, noRow, true) }.isInstanceOf(BusinessException::class.java)
        assertThat(reasonStatus(session, noRow)).isEqualTo("PENDING")
    }

    @Test
    fun `반려와 수정은 지각을 보존하고 승인 후에는 변경할 수 없다`() {
        val session = newSession()
        val member = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.LATE))
        submitWithEvidence(session, member, FAMILY_WEDDING)
        review(session, member, false)
        review(session, member, false)
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
        assertThat(reasonStatus(session, member)).isEqualTo("REJECTED")
        update(session, member, FAMILY_FUNERAL, null)
        assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
        review(session, member, true)
        review(session, member, true)
        listOf<() -> Unit>(
            { update(session, member, MARRIAGE_MEETING, null) },
            { submit(session, member, MARRIAGE_MEETING, null) },
            { commandService.deleteAbsenceReason(session.id!!, member) },
            { review(session, member, false) },
        ).forEach { action -> assertThatThrownBy { action() }.isInstanceOf(BusinessException::class.java) }
        assertThat(queryService.getMyAbsenceReason(session.id!!, member)!!.contents).isEqualTo(FAMILY_FUNERAL)
        assertThat(reasonStatus(session, member)).isEqualTo("APPROVED")
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    /** 승인 상태가 다시 같아져도 예전 버전으로 번복할 수 없고, 커밋된 결정만 알림을 만든다. */
    @Test
    fun `같은 심사 버전의 동시 정정은 한 번만 적용되고 승인 반려가 왕복해도 이전 요청은 거절한다`() {
        val session = newSession()
        val member = newMember()
        val sessionId = requireNotNull(session.id)
        attendancePort.save(Attendance(sessionId = sessionId, memberId = member, status = AttendanceStatus.ABSENT))
        submitWithEvidence(session, member, FAMILY_WEDDING)
        review(session, member, true)
        val previous = reviewVersion(session, member)
        val correction = AbsenceReasonReviewCommand(sessionId, member, false, previous, AttendanceStatus.ABSENT)

        val results = runConcurrently(2) { commandService.reviewAbsenceReason(correction) }
        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat((results.single { it.isFailure }.exceptionOrNull() as BusinessException).getCode())
            .isEqualTo(AttendanceExceptionCode.ABSENCE_REASON_REVIEW_VERSION_CONFLICT)
        assertThat(reasonStatus(session, member)).isEqualTo("REJECTED")
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.ABSENT)

        commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(sessionId, member, true, reviewVersion(session, member)))
        assertThatThrownBy { commandService.reviewAbsenceReason(correction) }
            .matches { it is BusinessException && it.getCode() == AttendanceExceptionCode.ABSENCE_REASON_REVIEW_VERSION_CONFLICT }
        assertThat(reasonStatus(session, member)).isEqualTo("APPROVED")
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(events.reviews.filter { it.memberId == member }.map { it.approved }).containsExactly(true, false, true)
    }

    /** 상태 저장뿐 아니라 실제 코드 입력을 확인하고, 거절된 요청이 기존 승인과 출석을 보존하는지 검사한다. */
    @Test
    fun `승인 취소로 인증을 다시 열면 코드 인증이 가능하고 당일 19시에는 정정 전체가 거절된다`() {
        val session = newSession(Instant.parse("2026-10-10T04:00:00Z"))
        val (openMember, closedMember) = List(2) { newMember() }
        val sessionId = requireNotNull(session.id)
        val previousClock = clock.instant()
        try {
            listOf(openMember, closedMember).forEach { member ->
                attendancePort.save(Attendance(sessionId = sessionId, memberId = member, status = AttendanceStatus.ABSENT))
                submitWithEvidence(session, member, FAMILY_WEDDING)
                review(session, member, true)
            }
            val beforeDeadline = session.lateParticipationDeadline().minusSeconds(1)
            clock.now = beforeDeadline
            val reopen =
                AbsenceReasonReviewCommand(sessionId, openMember, false, reviewVersion(session, openMember), AttendanceStatus.PENDING)
            assertThatThrownBy { commandService.reviewAbsenceReason(reopen) }
                .matches { it is BusinessException && it.getCode() == AttendanceExceptionCode.ATTENDANCE_REOPEN_CLOSED }
            assertThat(reasonStatus(session, openMember)).isEqualTo("APPROVED")
            assertThat(attendanceStatus(session, openMember)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)

            jdbcTemplate.update("update cohorts set is_active = true where cohort_id = ?", session.cohortId.value)
            commandService.reviewAbsenceReason(reopen)
            assertThat(reasonStatus(session, openMember)).isEqualTo("REJECTED")
            assertThat(attendanceRow(session, openMember)).isEqualTo(Triple("PENDING", false, false))
            val recorded = attendanceCommand.attendSession(AttendanceRecordCommand(sessionId, openMember, beforeDeadline, "4321"))
            assertThat(recorded.status).isEqualTo(AttendanceStatus.ABSENT)
            assertThat(attendancePort.findAttendanceBy(sessionId.value, openMember.value)?.lateParticipatedAt).isEqualTo(beforeDeadline)

            clock.now = session.lateParticipationDeadline()
            val closedCorrection =
                AbsenceReasonReviewCommand(
                    sessionId,
                    closedMember,
                    false,
                    reviewVersion(session, closedMember),
                    AttendanceStatus.PENDING,
                )
            assertThatThrownBy { commandService.reviewAbsenceReason(closedCorrection) }
                .matches { it is BusinessException && it.getCode() == AttendanceExceptionCode.ATTENDANCE_REOPEN_CLOSED }
            assertThat(reasonStatus(session, closedMember)).isEqualTo("APPROVED")
            assertThat(attendanceStatus(session, closedMember)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
            assertThat(events.reviews.filter { it.memberId == closedMember }.map { it.approved }).containsExactly(true)
        } finally {
            jdbcTemplate.update("update cohorts set is_active = false where cohort_id = ?", session.cohortId.value)
            clock.now = previousClock
        }
    }

    /** 일괄 요청에서 충돌 대상 앞에 정상 대상을 넣어, 일부만 먼저 저장되는 경로도 확인한다. */
    @Test
    fun `승인된 사유서와 충돌하는 단건과 일괄 변경은 다른 대상도 수정하지 않는다`() {
        val session = newSession()
        val (reviewed, other) = List(2) { newMember() }
        val sessionId = requireNotNull(session.id)
        listOf(reviewed, other).forEach { member ->
            attendancePort.save(Attendance(sessionId = sessionId, memberId = member, status = AttendanceStatus.PENDING))
        }
        submitWithEvidence(session, reviewed, FAMILY_WEDDING)
        review(session, reviewed, true)

        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(sessionId, reviewed, AttendanceStatus.PENDING))
        }.matches { it is BusinessException && it.getCode() == AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT }
        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatusBulk(sessionId, AttendanceStatus.ABSENT, listOf(other, reviewed))
        }.matches { it is BusinessException && it.getCode() == AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT }
        assertThat(reasonStatus(session, reviewed)).isEqualTo("APPROVED")
        assertThat(attendanceStatus(session, reviewed)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(attendanceStatus(session, other)).isEqualTo(AttendanceStatus.PENDING)
    }

    @Test
    fun `사유 유형별로 승인 결과가 정해지고 지각 인정은 기수별 승인 완료 순서로 2회까지만 쓴다`() {
        val member = newRealMember()
        val (w1, w2, w3, w4, w5) = cohortSessions(5)
        val otherCohort = newSession()
        (listOf(w1, w2, w3, w4, w5, otherCohort)).forEach { absent(it, member) }
        // 일반 지각·반려·검토 대기는 사용 횟수에 넣지 않는다.
        submitWithEvidence(w5, member, CODING_TEST)
        review(w5, member, false)
        submitWithEvidence(w4, member, BUSINESS_TRIP)
        listOf(w1, w2, w3).forEach { submitWithEvidence(it, member, CODING_TEST) }
        submitWithEvidence(otherCohort, member, CODING_TEST)

        // 제출 순서(w4 먼저)가 아니라 운영진 승인 완료 순서(w2 -> w1 -> w4 -> w3)로 센다.
        assertThat(approve(w2, member).reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        assertThat(item(w4, member).approvalPreview.single().attendanceStatus).isEqualTo(AttendanceStatus.LATE)
        assertThat(approve(w1, member).lateAllowance).isEqualTo(LateAllowanceUsage(2, 2))
        val preview = item(w4, member)
        assertThat(preview.lateAllowance).isEqualTo(LateAllowanceUsage(2, 2))
        assertThat(preview.approvalPreview.single().attendanceStatus).isEqualTo(AttendanceStatus.ABSENT)
        assertThatThrownBy { approve(w4, member, expected = AttendanceStatus.LATE) }
            .matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EXPECTED_RESULT_CHANGED) }
        assertThat(reasonStatus(w4, member)).isEqualTo("PENDING")
        assertThat(approve(w4, member, expected = AttendanceStatus.ABSENT).reviewOutcome)
            .isEqualTo(AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT)
        assertThat(approve(w3, member).reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT)

        assertThat(listOf(w1, w2, w3, w4, w5).map { attendanceStatus(it, member) }).containsExactly(
            AttendanceStatus.LATE,
            AttendanceStatus.LATE,
            AttendanceStatus.ABSENT,
            AttendanceStatus.ABSENT,
            AttendanceStatus.ABSENT,
        )
        // 다른 기수 한도는 따로 센다.
        assertThat(approve(otherCohort, member).reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        // 출석 인정 유형은 한도와 관계없이 인정결석이다.
        val family = cohortSession(w1, week = 6)
        absent(family, member)
        submitWithEvidence(family, member, FAMILY_FUNERAL)
        assertThat(approve(family, member).reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.EXCUSED)
        assertThat(attendanceStatus(family, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(item(w3, member).reReviewAvailable).isFalse()
        assertThat(events.reviews.filter { it.memberId == member }.map { it.outcome }).containsExactly(
            null,
            AbsenceReasonReviewOutcome.LATE_ALLOWANCE,
            AbsenceReasonReviewOutcome.LATE_ALLOWANCE,
            AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT,
            AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT,
            AbsenceReasonReviewOutcome.LATE_ALLOWANCE,
            AbsenceReasonReviewOutcome.EXCUSED,
        )
    }

    @Test
    fun `지각 인정 승인을 취소하면 한도 초과 결석이 승인 순서대로 후보가 되고 재심사할 때만 지각이 된다`() {
        val member = newRealMember()
        val (w1, w2, w3, w4) = cohortSessions(4)
        listOf(w1, w2, w3, w4).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
        }
        listOf(w1, w2, w4, w3).forEach { approve(it, member) }
        val reviewsBefore = events.reviews.count { it.memberId == member }

        val cancel =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w1.id!!, member, false, reviewVersion(w1, member), AttendanceStatus.ABSENT),
            )

        assertThat(cancel.changed).isTrue()
        assertThat(cancel.status).isEqualTo("REJECTED")
        assertThat(cancel.lateAllowance).isEqualTo(LateAllowanceUsage(1, 2))
        assertThat(cancel.freedLateAllowance).isEqualTo(1)
        assertThat(cancel.reReviewCandidates.map { it.sessionId }).containsExactly(w4.id!!.value, w3.id!!.value)
        val first = cancel.reReviewCandidates.first()
        assertThat(first.week).isEqualTo(w4.week)
        assertThat(first.attendanceStatus).isEqualTo("ABSENT")
        assertThat(first.reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT)
        assertThat(first.reviewVersion).isEqualTo(reviewVersion(w4, member))
        // 모달을 닫으면(재심사하지 않으면) 후보는 그대로 결석이다.
        assertThat(attendanceStatus(w4, member)).isEqualTo(AttendanceStatus.ABSENT)
        assertThat(item(w4, member).reReviewAvailable).isTrue()

        // 버전 없는 같은 결정은 이전처럼 아무것도 바꾸지 않는다.
        assertThat(approve(w4, member).changed).isFalse()
        assertThat(attendanceStatus(w4, member)).isEqualTo(AttendanceStatus.ABSENT)

        val reReview =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(
                    w4.id!!,
                    member,
                    true,
                    first.reviewVersion,
                    expectedAttendanceStatus = AttendanceStatus.LATE,
                ),
            )
        assertThat(reReview.changed).isTrue()
        assertThat(reReview.reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        assertThat(attendanceStatus(w4, member)).isEqualTo(AttendanceStatus.LATE)
        assertThat(item(w3, member).reReviewAvailable).isFalse()
        // 이전 버전 재요청은 거절하고, 최신 버전으로 같은 결과를 다시 요청하면 바꾸지 않는다.
        assertThatThrownBy {
            commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(w4.id!!, member, true, first.reviewVersion))
        }.matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_REVIEW_VERSION_CONFLICT) }
        assertThat(
            commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(w4.id!!, member, true, reviewVersion(w4, member))).changed,
        ).isFalse()
        // 승인 순서는 재심사로 바뀌지 않는다(처음 승인 시각 유지).
        assertThat(approvedAt(w4, member)).isBefore(approvedAt(w3, member))
        assertThat(events.reviews.filter { it.memberId == member }.drop(reviewsBefore).take(2).map { it.outcome })
            .containsExactly(null, AbsenceReasonReviewOutcome.LATE_ALLOWANCE)

        // 지각 인정을 하나만 쓴 상태에서 취소해도 비운 횟수는 1 이다.
        val w4Cancel =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w4.id!!, member, false, reviewVersion(w4, member), AttendanceStatus.ABSENT),
            )
        assertThat(w4Cancel.freedLateAllowance).isEqualTo(1)
        assertThat(w4Cancel.lateAllowance).isEqualTo(LateAllowanceUsage(1, 2))
        assertThat(w4Cancel.reReviewCandidates.map { it.sessionId }).containsExactly(w3.id!!.value)

        // 출석 인정 유형 취소나 한도 초과 취소는 한도를 비우지 않아 후보가 없다.
        val w3Cancel =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w3.id!!, member, false, reviewVersion(w3, member), AttendanceStatus.ABSENT),
            )
        assertThat(w3Cancel.reReviewCandidates).isEmpty()
        assertThat(w3Cancel.freedLateAllowance).isZero()
    }

    @Test
    fun `같은 회원의 다른 주차 승인이 동시에 와도 회원 잠금으로 직렬화되어 지각 인정은 2회만 남는다`() {
        repeat(3) {
            val member = newRealMember()
            val sessions = cohortSessions(5)
            sessions.forEach {
                absent(it, member)
                submitWithEvidence(it, member, CODING_TEST)
            }

            val results = runConcurrently(sessions.size) { index -> approve(sessions[index], member) }

            assertThat(results).allMatch { it.isSuccess }
            val outcomes = results.map { it.getOrThrow().reviewOutcome }
            assertThat(outcomes.count { it == AbsenceReasonReviewOutcome.LATE_ALLOWANCE }).isEqualTo(2)
            assertThat(outcomes.count { it == AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT }).isEqualTo(3)
            assertThat(sessions.count { attendanceStatus(it, member) == AttendanceStatus.LATE }).isEqualTo(2)
            assertThat(item(sessions.first(), member).lateAllowance).isEqualTo(LateAllowanceUsage(2, 2))
        }
    }

    @Test
    fun `승인된 지각 인정과 같은 상태의 일반 수정은 허용하고 다른 상태는 409-04 로 막는다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        submitWithEvidence(session, member, CODING_TEST)
        approve(session, member)

        attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.LATE))
        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.EXCUSED_ABSENT))
        }.matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
            .hasMessage("이미 승인된 사유서가 있어요. 사유서 심사에서 출석을 정정해 주세요.")
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
        // 조퇴만 남기면 승인한 지각이 사라지므로 정정이어도 사유서 심사에서 바꾼다.
        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatus(
                AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.EARLY_LEAVE, correction = true),
            )
        }.matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
        // 승인된 지각에 실제 조퇴를 더하면 지각을 지키므로 지각+조퇴로 기록할 수 있다.
        attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.LATE_AND_EARLY_LEAVE))
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        // 같은 결정을 다시 보내도 조퇴를 지운 지각으로 되돌리지 않는다.
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, member, true, reviewVersion(session, member)),
        )
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        // 조퇴를 잘못 입력했으면 정정으로 승인 결과(지각)만 남긴다.
        attendanceCommand.updateAttendanceStatus(
            AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.LATE, correction = true),
        )
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `조퇴가 기록된 세션은 지각 인정 유형으로 승인할 수 없고 아무것도 바꾸지 않는다`() {
        val member = newRealMember()
        val (earlyLeave, lateAndEarly) = cohortSessions(2)
        val recorded = mapOf(earlyLeave to AttendanceStatus.EARLY_LEAVE, lateAndEarly to AttendanceStatus.LATE_AND_EARLY_LEAVE)
        recorded.forEach { (session, status) ->
            absent(session, member)
            correctAttendance(session, member, status)
            submitWithEvidence(session, member, BUSINESS_TRIP)
        }

        recorded.forEach { (session, status) ->
            assertThat(item(session, member).approvalPreview).isEmpty()
            // 조퇴가 기록되기 전에 본 예상 결과를 보내도 같은 이유로 거절한다.
            listOf(null, AttendanceStatus.LATE).forEach { expected ->
                assertThatThrownBy { approve(session, member, expected) }
                    .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
            }
            assertThat(attendanceStatus(session, member)).isEqualTo(status)
            assertThat(item(session, member).status).isEqualTo("PENDING")
            assertThat(item(session, member).lateAllowance).isEqualTo(LateAllowanceUsage(0, 2))
        }

        // 반려는 조퇴 기록을 그대로 두고, 잘못 입력한 조퇴는 정정하면 승인할 수 있다.
        commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(lateAndEarly.id!!, member, false))
        assertThat(attendanceStatus(lateAndEarly, member)).isEqualTo(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        correctAttendance(earlyLeave, member, AttendanceStatus.ABSENT)
        val preview = item(earlyLeave, member).approvalPreview.single()
        assertThat(preview.attendanceStatus).isEqualTo(AttendanceStatus.LATE)
        approve(earlyLeave, member, preview.attendanceStatus)
        assertThat(attendanceStatus(earlyLeave, member)).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `지각 인정 한도를 다 쓴 회원도 조퇴 기록을 결석으로 바꾸는 승인은 막는다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        listOf(w1, w2, w3).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
        }
        listOf(w1, w2).forEach { approve(it, member) }
        correctAttendance(w3, member, AttendanceStatus.EARLY_LEAVE)

        assertThat(item(w3, member).approvalPreview).isEmpty()
        assertThatThrownBy { approve(w3, member) }
            .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
        assertThat(attendanceStatus(w3, member)).isEqualTo(AttendanceStatus.EARLY_LEAVE)
    }

    @Test
    fun `출석 기록이 둘이면 가장 최근 기록의 조퇴 여부로 승인과 덮어쓰기를 막는다`() {
        val member = newRealMember()
        val (oldEarlyLeave, latestEarlyLeave, latestLate) = cohortSessions(3)
        record(oldEarlyLeave, member, AttendanceStatus.EARLY_LEAVE, AttendanceStatus.ABSENT)
        record(latestEarlyLeave, member, AttendanceStatus.ABSENT, AttendanceStatus.EARLY_LEAVE)
        record(latestLate, member, AttendanceStatus.PRESENT, AttendanceStatus.LATE)
        listOf(oldEarlyLeave, latestEarlyLeave).forEach { submitWithEvidence(it, member, BUSINESS_TRIP) }

        assertThat(item(latestEarlyLeave, member).approvalPreview).isEmpty()
        assertThatThrownBy { approve(latestEarlyLeave, member) }
            .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
        assertThat(item(oldEarlyLeave, member).approvalPreview.single().attendanceStatus).isEqualTo(AttendanceStatus.LATE)
        approve(oldEarlyLeave, member, AttendanceStatus.LATE)
        assertThat(attendanceStatus(oldEarlyLeave, member)).isEqualTo(AttendanceStatus.LATE)
        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(latestLate.id!!, member, AttendanceStatus.EARLY_LEAVE))
        }.matches { it.hasCode(AttendanceExceptionCode.LATE_AND_EARLY_LEAVE_REQUIRED) }
    }

    @Test
    fun `지각 인정 승인과 조퇴 기록이 동시에 와도 하나만 반영된다`() {
        repeat(3) {
            val member = newRealMember()
            val session = cohortSessions(1).single()
            absent(session, member)
            submitWithEvidence(session, member, BUSINESS_TRIP)

            val (approval, earlyLeave) =
                runConcurrently<Any>(2) { index ->
                    if (index == 0) approve(session, member) else correctAttendance(session, member, AttendanceStatus.EARLY_LEAVE)
                }

            assertThat(listOf(approval, earlyLeave).count { it.isSuccess }).isEqualTo(1)
            if (approval.isSuccess) {
                assertThat(earlyLeave.exceptionOrNull()!!)
                    .matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
                assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
            } else {
                assertThat(approval.exceptionOrNull()!!)
                    .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
                assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EARLY_LEAVE)
                assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
            }
        }
    }

    @Test
    fun `전에 정한 유형을 조퇴 때문에 쓸 수 없는 자유 입력 사유서는 유형을 다시 골라야 한다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        insertLegacyReason(session, member, "예전 자유 사유", "PENDING")
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, member, true, reasonType = AbsenceReasonType.CODING_TEST_JOB),
        )
        assertThat(item(session, member).requiresReasonType).isFalse()

        // 승인을 취소하며 조퇴로 정정하면 유형은 남지만 그 유형으로는 승인할 수 없다.
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(
                session.id!!,
                member,
                false,
                reviewVersion(session, member),
                finalAttendanceStatus = AttendanceStatus.EARLY_LEAVE,
            ),
        )
        val rejected = item(session, member)
        assertThat(rejected.reasonType).isEqualTo(AbsenceReasonType.CODING_TEST_JOB)
        assertThat(rejected.requiresReasonType).isTrue()
    }

    @Test
    fun `조퇴가 기록된 자유 입력 사유서는 출석 인정 유형만 고를 수 있다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        correctAttendance(session, member, AttendanceStatus.EARLY_LEAVE)
        insertLegacyReason(session, member, "예전 자유 사유", "PENDING")

        assertThat(item(session, member).approvalPreview.map { it.reasonType }).containsExactly(
            AbsenceReasonType.FAMILY_WEDDING,
            AbsenceReasonType.FAMILY_FUNERAL,
            AbsenceReasonType.MARRIAGE_MEETING,
        )
        assertThatThrownBy {
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(session.id!!, member, true, reasonType = AbsenceReasonType.CODING_TEST_JOB),
            )
        }.matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }

        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, member, true, reasonType = AbsenceReasonType.FAMILY_FUNERAL),
        )
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    @Test
    fun `지각 인정으로 승인된 뒤 조퇴가 더해진 사유서는 지각+조퇴를 유지한 채 유형을 다시 정할 수 있다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        insertLegacyReason(session, member, "예전 자유 사유", "PENDING")
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, member, true, reasonType = AbsenceReasonType.CODING_TEST_JOB),
        )
        attendanceCommand.updateAttendanceStatus(
            AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.LATE_AND_EARLY_LEAVE),
        )

        fun reReview(expected: AttendanceStatus) =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(
                    session.id!!,
                    member,
                    true,
                    reviewVersion(session, member),
                    reasonType = AbsenceReasonType.BUSINESS_TRIP,
                    expectedAttendanceStatus = expected,
                ),
            )
        // 조퇴가 더해지기 전에 본 결과로는 바꾸지 않는다.
        assertThatThrownBy { reReview(AttendanceStatus.LATE) }
            .matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_EXPECTED_RESULT_CHANGED) }

        val preview = item(session, member).approvalPreview.single { it.reasonType == AbsenceReasonType.BUSINESS_TRIP }
        assertThat(preview.attendanceStatus).isEqualTo(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        assertThat(reReview(preview.attendanceStatus).reasonType).isEqualTo(AbsenceReasonType.BUSINESS_TRIP)
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        assertThat(item(session, member).lateAllowance).isEqualTo(LateAllowanceUsage(1, 2))
    }

    @Test
    fun `출석이나 지각이 기록된 세션은 지각 인정 유형으로 승인할 수 없고 아무것도 바꾸지 않는다`() {
        val member = newRealMember()
        val (present, late, pending) = cohortSessions(3)
        val recorded = mapOf(present to AttendanceStatus.PRESENT, late to AttendanceStatus.LATE)
        recorded.forEach { (session, status) -> record(session, member, status) }
        record(pending, member, AttendanceStatus.PENDING)
        listOf(present, late, pending).forEach { submitWithEvidence(it, member, BUSINESS_TRIP) }

        recorded.forEach { (session, status) ->
            assertThat(item(session, member).approvalPreview).isEmpty()
            // 출석이 기록되기 전에 본 예상 결과를 보내도 같은 이유로 거절한다.
            listOf(null, AttendanceStatus.LATE, AttendanceStatus.ABSENT).forEach { expected ->
                assertThatThrownBy { approve(session, member, expected) }
                    .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
            }
            assertThat(attendanceStatus(session, member)).isEqualTo(status)
            assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
            assertThat(item(session, member).lateAllowance).isEqualTo(LateAllowanceUsage(0, 2))
        }

        // 반려는 기록을 그대로 두고, 잘못된 기록은 정정하면 승인할 수 있다.
        review(present, member, approved = false)
        assertThat(attendanceStatus(present, member)).isEqualTo(AttendanceStatus.PRESENT)
        attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(late.id!!, member, AttendanceStatus.ABSENT))
        // 결석과 미인증은 그대로 승인한다.
        listOf(late, pending).forEach {
            approve(it, member, item(it, member).approvalPreview.single().attendanceStatus)
            assertThat(attendanceStatus(it, member)).isEqualTo(AttendanceStatus.LATE)
        }
    }

    @Test
    fun `지각 인정 한도를 다 쓴 회원도 출석 기록을 결석으로 바꾸는 승인은 막는다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        listOf(w1, w2).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
            approve(it, member)
        }
        record(w3, member, AttendanceStatus.LATE)
        submitWithEvidence(w3, member, BUSINESS_TRIP)

        assertThat(item(w3, member).approvalPreview).isEmpty()
        assertThatThrownBy { approve(w3, member) }
            .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
        assertThat(attendanceStatus(w3, member)).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `출석이 기록된 자유 입력 사유서는 출석 인정 유형만 고를 수 있고 전에 정한 지각 인정 유형은 다시 고른다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        insertLegacyReason(session, member, "예전 자유 사유", "PENDING")

        fun approveAs(type: AbsenceReasonType) =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(session.id!!, member, true, reviewVersion(session, member), reasonType = type),
            )
        approveAs(AbsenceReasonType.CODING_TEST_JOB)
        assertThat(item(session, member).requiresReasonType).isFalse()

        // 승인을 취소하며 출석으로 정정하면 유형은 남지만 그 유형으로는 승인할 수 없다.
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(
                session.id!!,
                member,
                false,
                reviewVersion(session, member),
                finalAttendanceStatus = AttendanceStatus.PRESENT,
            ),
        )
        val rejected = item(session, member)
        assertThat(rejected.reasonType).isEqualTo(AbsenceReasonType.CODING_TEST_JOB)
        assertThat(rejected.requiresReasonType).isTrue()
        assertThat(rejected.approvalPreview.map { it.reasonType }).containsExactly(
            AbsenceReasonType.FAMILY_WEDDING,
            AbsenceReasonType.FAMILY_FUNERAL,
            AbsenceReasonType.MARRIAGE_MEETING,
        )
        assertThatThrownBy { approveAs(AbsenceReasonType.CODING_TEST_JOB) }
            .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
        approveAs(AbsenceReasonType.FAMILY_FUNERAL)
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    @Test
    fun `출석 기록이 둘이면 가장 최근 기록으로 지각 인정 승인을 막는다`() {
        val member = newRealMember()
        val (latestAbsent, latestPresent) = cohortSessions(2)
        record(latestAbsent, member, AttendanceStatus.PRESENT, AttendanceStatus.ABSENT)
        record(latestPresent, member, AttendanceStatus.ABSENT, AttendanceStatus.PRESENT)
        listOf(latestAbsent, latestPresent).forEach { submitWithEvidence(it, member, BUSINESS_TRIP) }

        assertThat(item(latestPresent, member).approvalPreview).isEmpty()
        assertThatThrownBy { approve(latestPresent, member) }
            .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
        assertThat(item(latestAbsent, member).approvalPreview.single().attendanceStatus).isEqualTo(AttendanceStatus.LATE)
        approve(latestAbsent, member, AttendanceStatus.LATE)
        assertThat(attendanceStatus(latestAbsent, member)).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `지금 쓰지 않는 출석 상태가 남은 세션도 사유서 목록을 조회할 수 있다`() {
        val submitter = newRealMember()
        val submitterWithOldStatus = newRealMember()
        val other = newRealMember()
        val session = cohortSessions(1).single()
        listOf(submitter, submitterWithOldStatus, other).forEach { absent(session, it) }
        listOf(submitter, submitterWithOldStatus).forEach { submitWithEvidence(session, it, BUSINESS_TRIP) }
        jdbcTemplate.update(
            "update attendances set status = 'REMOVED_STATUS' where session_id = ? and member_id in (?, ?)",
            session.id!!.value,
            submitterWithOldStatus.value,
            other.value,
        )

        assertThat(queryService.getSessionAbsenceReasons(session.id!!).reasons.map { it.memberId })
            .containsExactlyInAnyOrder(submitter.value, submitterWithOldStatus.value)
        assertThat(item(session, submitter).approvalPreview.single().attendanceStatus).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `출석 기록이 없거나 지금 쓰지 않는 상태면 미리보기를 주지 않고 승인도 거절한다`() {
        val oldStatus = newRealMember()
        val noRecord = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, oldStatus)
        listOf(oldStatus, noRecord).forEach { submitWithEvidence(session, it, FAMILY_WEDDING) }
        makeStatusUnsupported(session, oldStatus)

        mapOf(
            oldStatus to AttendanceExceptionCode.ATTENDANCE_STATUS_UNSUPPORTED,
            noRecord to AttendanceExceptionCode.ATTENDANCE_NOT_FOUND,
        ).forEach { (member, code) ->
            assertThat(item(session, member).approvalPreview).isEmpty()
            assertThatThrownBy { approve(session, member) }.matches { it.hasCode(code) }
            assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
        }

        // 출석을 정정하면 승인할 수 있다.
        attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(session.id!!, oldStatus, AttendanceStatus.ABSENT))
        approve(session, oldStatus, item(session, oldStatus).approvalPreview.single().attendanceStatus)
        assertThat(attendanceStatus(session, oldStatus)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    @Test
    fun `재심사 후보에 지금 쓰지 않는 출석 상태가 있어도 다른 주차 정정은 처리한다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        listOf(w1, w2, w3).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
            approve(it, member)
        }
        makeStatusUnsupported(w3, member)

        val rejected =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(
                    w1.id!!,
                    member,
                    false,
                    reviewVersion(w1, member),
                    finalAttendanceStatus = AttendanceStatus.ABSENT,
                ),
            )

        assertThat(rejected.reReviewCandidates.single().sessionId).isEqualTo(w3.id!!.value)
        assertThat(rejected.reReviewCandidates.single().attendanceStatus).isNull()
        assertThat(reasonStatus(w1, member)).isEqualTo("REJECTED")
        assertThat(item(w3, member).reReviewAvailable).isFalse()
    }

    @Test
    fun `마감 뒤 참여한 회원은 한도가 남으면 지각으로 승인되고 한도를 넘어 결석이어도 참여 기록이 남는다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        val participatedAt = Instant.parse("2026-10-10T07:00:00Z")
        listOf(w1, w2, w3).forEach {
            attendancePort.save(
                Attendance(
                    sessionId = it.id!!,
                    memberId = member,
                    status = AttendanceStatus.ABSENT,
                    attendedAt = participatedAt,
                    lateParticipatedAt = participatedAt,
                ),
            )
            submitWithEvidence(it, member, BUSINESS_TRIP)
            approve(it, member, item(it, member).approvalPreview.single().attendanceStatus)
        }

        fun row(session: Session) = attendancePort.findAttendanceBy(session.id!!.value, member.value)!!
        assertThat(listOf(w1, w2, w3).map { row(it).status })
            .containsExactly(AttendanceStatus.LATE, AttendanceStatus.LATE, AttendanceStatus.ABSENT)
        assertThat(row(w3).lateParticipatedAt).isEqualTo(participatedAt)
        assertThat(listOf(w1, w2, w3)).allMatch { row(it).isSessionFeedbackEligible() }

        // 지각으로 승인했다가 취소하든 한도 초과 결석을 취소하든, 결석으로 반려하면 참여 기록이 남아 있다.
        listOf(w1, w3).forEach {
            rejectAs(it, member, AttendanceStatus.ABSENT)
            assertThat(row(it).lateParticipatedAt).isEqualTo(participatedAt)
            assertThat(row(it).isSessionFeedbackEligible()).isTrue()
        }
        // 운영진이 출석을 직접 결석으로 정하면 기존처럼 지운다.
        attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(w3.id!!, member, AttendanceStatus.ABSENT))
        assertThat(row(w3).lateParticipatedAt).isNull()
    }

    private fun rejectAs(
        session: Session,
        member: MemberId,
        status: AttendanceStatus,
    ) = commandService.reviewAbsenceReason(
        AbsenceReasonReviewCommand(
            session.id!!,
            member,
            false,
            reviewVersion(session, member),
            finalAttendanceStatus = status,
        ),
    )

    @Test
    fun `승인 결과와 달리 이미 참여한 기록이면 재심사할 수 있다고 하지 않는다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        listOf(w1, w2, w3).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
            approve(it, member)
        }
        rejectAs(w1, member, AttendanceStatus.ABSENT)
        assertThat(item(w3, member).reReviewAvailable).isTrue()

        jdbcTemplate.update(
            "update attendances set status = 'PRESENT' where session_id = ? and member_id = ?",
            w3.id!!.value,
            member.value,
        )
        assertThat(item(w3, member).approvalPreview).isEmpty()
        assertThat(item(w3, member).reReviewAvailable).isFalse()
    }

    private fun makeStatusUnsupported(
        session: Session,
        member: MemberId,
    ) = jdbcTemplate.update(
        "update attendances set status = 'REMOVED_STATUS' where session_id = ? and member_id = ?",
        session.id!!.value,
        member.value,
    )

    @Test
    fun `지각 인정 승인과 출석 기록이 동시에 와도 하나만 반영된다`() {
        repeat(3) {
            val member = newRealMember()
            val session = cohortSessions(1).single()
            absent(session, member)
            submitWithEvidence(session, member, BUSINESS_TRIP)

            val (approval, attendance) =
                runConcurrently<Any>(2) { index ->
                    if (index == 0) {
                        approve(session, member)
                    } else {
                        attendanceCommand.updateAttendanceStatus(
                            AttendanceStatusUpdateCommand(session.id!!, member, AttendanceStatus.PRESENT),
                        )
                    }
                }

            assertThat(listOf(approval, attendance).count { it.isSuccess }).isEqualTo(1)
            if (approval.isSuccess) {
                assertThat(attendance.exceptionOrNull()!!)
                    .matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
                assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
            } else {
                assertThat(approval.exceptionOrNull()!!)
                    .matches { it.hasCode(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE) }
                assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.PRESENT)
                assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
            }
        }
    }

    @Test
    fun `일괄 수정은 승인 결과와 같은 상태면 허용하고 다른 상태가 하나라도 섞이면 전체를 409-04 로 막는다`() {
        val approvedMember = newRealMember()
        val other = newRealMember()
        val session = cohortSessions(1).single()
        listOf(approvedMember, other).forEach { absent(session, it) }
        submitWithEvidence(session, approvedMember, CODING_TEST)
        approve(session, approvedMember)

        attendanceCommand.updateAttendanceStatusBulk(session.id!!, AttendanceStatus.LATE, listOf(other, approvedMember))
        assertThat(listOf(approvedMember, other).map { attendanceStatus(session, it) })
            .containsOnly(AttendanceStatus.LATE)

        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatusBulk(session.id!!, AttendanceStatus.EXCUSED_ABSENT, listOf(other, approvedMember))
        }.matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
        assertThat(listOf(approvedMember, other).map { attendanceStatus(session, it) })
            .containsOnly(AttendanceStatus.LATE)
    }

    @Test
    fun `살아 있는 출석 기록이 둘이어도 가장 최근 기록으로 승인·정정하고 다른 주차 후보를 돌려준다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        // 심사하는 주차(w1)와 재심사 후보 주차(w3) 모두 기록이 둘. 최근 기록은 결석이다.
        listOf(w1, w3).forEach {
            attendancePort.save(Attendance(sessionId = it.id!!, memberId = member, status = AttendanceStatus.PENDING))
        }
        listOf(w1, w2, w3).forEach {
            absent(it, member)
            submitWithEvidence(it, member, BUSINESS_TRIP)
        }

        assertThat(listOf(w1, w2, w3).map { approve(it, member).reviewOutcome }).containsExactly(
            AbsenceReasonReviewOutcome.LATE_ALLOWANCE,
            AbsenceReasonReviewOutcome.LATE_ALLOWANCE,
            AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT,
        )
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.LATE)

        val reversed =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(
                    w1.id!!,
                    member,
                    false,
                    reviewVersion(w1, member),
                    finalAttendanceStatus = AttendanceStatus.ABSENT,
                ),
            )
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.ABSENT)
        assertThat(reversed.reReviewCandidates.map { it.sessionId to it.attendanceStatus })
            .containsExactly(w3.id!!.value to AttendanceStatus.ABSENT.name)
        assertThat(item(w3, member).reReviewAvailable).isTrue()

        // 삭제된 세션은 심사할 수 없으므로 재심사 가능으로 표시하지 않는다.
        jdbcTemplate.update("update sessions set deleted_at = ? where session_id = ?", Timestamp.from(Instant.now()), w3.id!!.value)
        assertThat(item(w3, member).reReviewAvailable).isFalse()
        assertThat(item(w3, member).approvalPreview).isEmpty()
    }

    @Test
    fun `새 사유는 정해진 선택지만 받고 기존 자유 입력은 원문 그대로일 때만 유지한다`() {
        val member = newMember()
        val session = newSession()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))
        assertThatThrownBy { submit(session, member, "아파서 병원 다녀옴", listOf(newImage(member))) }
            .matches { it.hasCode(AttendanceExceptionCode.UNSUPPORTED_ABSENCE_REASON_TYPE) }
        assertThat(reasonCount(member)).isZero()

        val legacy = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = legacy, status = AttendanceStatus.ABSENT))
        insertLegacyReason(session, legacy, "예전 자유 사유", "REJECTED")
        assertThatThrownBy { update(session, legacy, "다른 자유 사유", listOf(newImage(legacy))) }
            .matches { it.hasCode(AttendanceExceptionCode.UNSUPPORTED_ABSENCE_REASON_TYPE) }
        update(session, legacy, "예전 자유 사유", listOf(newImage(legacy)))
        assertThat(item(session, legacy).requiresReasonType).isTrue()
        assertThat(item(session, legacy).approvalPreview.map { it.reasonType }).containsExactlyElementsOf(AbsenceReasonType.entries)
        // 선택지로 정해진 사유는 다른 유형으로 승인할 수 없다.
        val classified = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = classified, status = AttendanceStatus.ABSENT))
        submitWithEvidence(session, classified, CODING_TEST)
        assertThatThrownBy {
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(session.id!!, classified, true, reasonType = AbsenceReasonType.FAMILY_WEDDING),
            )
        }.matches { it.hasCode(AttendanceExceptionCode.ABSENCE_REASON_TYPE_MISMATCH) }

        // 운영진이 고른 유형으로 승인하면 저장되고, 이후 결과 계산에 쓴다.
        val approved =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(session.id!!, legacy, true, reasonType = AbsenceReasonType.BUSINESS_TRIP),
            )
        assertThat(approved.reasonType).isEqualTo(AbsenceReasonType.BUSINESS_TRIP)
        assertThat(attendanceStatus(session, legacy)).isEqualTo(AttendanceStatus.LATE)
    }

    @Test
    fun `규정 도입 전 승인은 사용 횟수에 넣지 않고 출석도 그대로 둔다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        attendancePort.save(Attendance(sessionId = w1.id!!, memberId = member, status = AttendanceStatus.EXCUSED_ABSENT))
        insertLegacyReason(w1, member, CODING_TEST, "APPROVED")
        listOf(w2, w3).forEach {
            absent(it, member)
            submitWithEvidence(it, member, CODING_TEST)
            approve(it, member)
        }

        assertThat(listOf(w1, w2, w3).map { attendanceStatus(it, member) })
            .containsExactly(AttendanceStatus.EXCUSED_ABSENT, AttendanceStatus.LATE, AttendanceStatus.LATE)
        val legacy = item(w1, member)
        assertThat(legacy.reviewOutcome).isNull()
        assertThat(legacy.lateAllowance).isEqualTo(LateAllowanceUsage(2, 2))
        // 버전 없는 같은 결정은 과거 기록을 바꾸지 않는다.
        assertThat(approve(w1, member).changed).isFalse()
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        // 일반 출석 수정은 과거 승인의 반영 상태(인정결석)만 허용한다.
        assertThatThrownBy {
            attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(w1.id!!, member, AttendanceStatus.LATE))
        }.matches { it.hasCode(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT) }
    }

    @Test
    fun `자유 입력 사유서의 유형 재심사는 출석 결과가 바뀔 때만 알리고 지각 인정에서 벗어나면 후보를 준다`() {
        val member = newRealMember()
        val (w1, w2, w3) = cohortSessions(3)
        listOf(w1, w2, w3).forEach { absent(it, member) }
        insertLegacyReason(w1, member, "예전 자유 사유", "PENDING")
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(w1.id!!, member, true, reasonType = AbsenceReasonType.CODING_TEST_JOB),
        )
        listOf(w2, w3).forEach {
            submitWithEvidence(it, member, BUSINESS_TRIP)
            approve(it, member)
        }
        assertThat(attendanceStatus(w3, member)).isEqualTo(AttendanceStatus.ABSENT)
        // 운영진이 정한 유형이 있어도 자유 입력은 다시 고를 수 있다.
        assertThat(item(w1, member).approvalPreview.map { it.reasonType }).containsExactlyElementsOf(AbsenceReasonType.entries)
        val before = events.reviews.count { it.memberId == member }

        // 같은 지각 인정 계열로 유형만 바꾸면 출석 결과가 같아 알리지 않는다.
        val sameResult =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member), reasonType = AbsenceReasonType.BUSINESS_TRIP),
            )
        assertThat(sameResult.changed).isTrue()
        assertThat(sameResult.reasonType).isEqualTo(AbsenceReasonType.BUSINESS_TRIP)
        assertThat(events.reviews.count { it.memberId == member }).isEqualTo(before)

        // 출석 인정 유형으로 바꾸면 지각 인정 한도가 비어 한도 초과 결석이 후보가 된다.
        val excused =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member), reasonType = AbsenceReasonType.FAMILY_FUNERAL),
            )
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(excused.freedLateAllowance).isEqualTo(1)
        assertThat(excused.reReviewCandidates.map { it.sessionId }).containsExactly(w3.id!!.value)
        assertThat(events.reviews.filter { it.memberId == member }.drop(before).map { it.outcome })
            .containsExactly(AbsenceReasonReviewOutcome.EXCUSED)

        // 승인으로 나올 수 없는 예상 출석은 요청 오류다.
        assertThatThrownBy { approve(w3, member, expected = AttendanceStatus.PRESENT) }
            .matches { it.hasCode(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION) }
    }

    @Test
    fun `규정 도입 전 승인은 이전 버전과 v3 모두 버전이 있어도 다시 계산하지 않고 미리보기를 주지 않는다`() {
        val member = newRealMember()
        val w1 = cohortSessions(1).single()
        attendancePort.save(Attendance(sessionId = w1.id!!, memberId = member, status = AttendanceStatus.EXCUSED_ABSENT))
        insertLegacyReason(w1, member, CODING_TEST, "APPROVED")

        val v2 =
            commandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member), allowReReview = false),
            )
        assertThat(v2.changed).isFalse()
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(item(w1, member).reviewOutcome).isNull()

        val v3 = commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member)))
        assertThat(v3.changed).isFalse()
        assertThat(v3.reasonType).isEqualTo(AbsenceReasonType.CODING_TEST_JOB)
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(item(w1, member).reviewOutcome).isNull()
        assertThat(item(w1, member).approvalPreview).isEmpty()
        assertThat(item(w1, member).lateAllowance).isEqualTo(LateAllowanceUsage(0, 2))
        // 유형을 모르는 자유 입력이어도 승인할 수 있는 유형이 없으면 고르라고 하지 않는다.
        val freeText = newRealMember()
        record(w1, freeText, AttendanceStatus.EXCUSED_ABSENT)
        insertLegacyReason(w1, freeText, "예전 자유 사유", "APPROVED")
        assertThat(item(w1, freeText).approvalPreview).isEmpty()
        assertThat(item(w1, freeText).requiresReasonType).isFalse()

        // 불참한 회원에게 새 규정을 적용하려면 출석을 결석으로 지정해 반려한 뒤 다시 승인한다.
        commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(w1.id!!, member, false, reviewVersion(w1, member), finalAttendanceStatus = AttendanceStatus.ABSENT),
        )
        val reApproved = commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member)))
        assertThat(reApproved.changed).isTrue()
        assertThat(reApproved.reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.LATE)
        assertThat(item(w1, member).lateAllowance).isEqualTo(LateAllowanceUsage(1, 2))
    }

    @Test
    fun `승인 상태가 아닌 사유서에 남은 승인 결과는 읽지 않고 다시 승인하면 새로 정한다`() {
        val member = newRealMember()
        val w1 = cohortSessions(1).single()
        absent(w1, member)
        // 구버전 앱이 반려하면서 승인 결과·시각을 지우지 않은 행
        insertLegacyReason(w1, member, CODING_TEST, "REJECTED")
        jdbcTemplate.update(
            "update absence_reasons set review_outcome = 'EXCUSED', approved_at = ? where session_id = ? and member_id = ?",
            Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")),
            w1.id!!.value,
            member.value,
        )

        assertThat(item(w1, member).reviewOutcome).isNull()
        assertThat(item(w1, member).approvedAt).isNull()

        val approved = commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(w1.id!!, member, true, reviewVersion(w1, member)))
        assertThat(approved.reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        assertThat(attendanceStatus(w1, member)).isEqualTo(AttendanceStatus.LATE)
        assertThat(approvedAt(w1, member)).isNotEqualTo(Instant.parse("2026-01-01T00:00:00Z"))
    }

    @Test
    fun `승인 결과와 실제 출석이 어긋나 있으면 같은 유형 재심사로 출석을 결과에 맞춘다`() {
        val member = newRealMember()
        val session = cohortSessions(1).single()
        absent(session, member)
        submitWithEvidence(session, member, CODING_TEST)
        approve(session, member)
        // 앱 롤백 중 이전 버전이 출석만 인정결석으로 바꾼 상황
        jdbcTemplate.update(
            "update attendances set status = 'EXCUSED_ABSENT' where session_id = ? and member_id = ?",
            session.id!!.value,
            member.value,
        )
        val before = events.reviews.count { it.memberId == member }

        val repaired =
            commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(session.id!!, member, true, reviewVersion(session, member)))

        assertThat(repaired.changed).isTrue()
        assertThat(repaired.reviewOutcome).isEqualTo(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.LATE)
        assertThat(events.reviews.filter { it.memberId == member }.drop(before).map { it.outcome })
            .containsExactly(AbsenceReasonReviewOutcome.LATE_ALLOWANCE)
        // 맞춘 뒤 같은 재심사는 바꾸지 않는다.
        assertThat(
            commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(session.id!!, member, true, reviewVersion(session, member))).changed,
        ).isFalse()
    }

    private fun approve(
        session: Session,
        member: MemberId,
        expected: AttendanceStatus? = null,
    ): AbsenceReasonReviewResponse {
        // 고정 시계라 순차 승인의 승인 시각이 겹치지 않게 1µs 씩 옮긴다(동시 요청은 회원 잠금이 순서를 정한다).
        synchronized(clock) { clock.now = clock.now.plusNanos(1_000) }
        return commandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(session.id!!, member, true, expectedAttendanceStatus = expected),
        )
    }

    private fun item(
        session: Session,
        member: MemberId,
    ): SessionAbsenceReasonItem = queryService.getSessionAbsenceReasons(session.id!!).reasons.single { it.memberId == member.value }

    private fun absent(
        session: Session,
        member: MemberId,
    ) = attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))

    /** 출석 행을 순서대로 만든다. 마지막이 가장 최근 기록이다. */
    private fun record(
        session: Session,
        member: MemberId,
        vararg statuses: AttendanceStatus,
    ) = statuses.forEach { attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = it)) }

    private fun correctAttendance(
        session: Session,
        member: MemberId,
        status: AttendanceStatus,
    ) = attendanceCommand.updateAttendanceStatus(AttendanceStatusUpdateCommand(session.id!!, member, status, correction = true))

    private fun approvedAt(
        session: Session,
        member: MemberId,
    ): Instant =
        jdbcTemplate.queryForObject(
            "select approved_at from absence_reasons where session_id = ? and member_id = ?",
            Timestamp::class.java,
            session.id!!.value,
            member.value,
        )!!.toInstant()

    private fun newRealMember(): MemberId = newMember()

    /** 한 기수에 주차가 다른 세션을 만든다. */
    private fun cohortSessions(count: Int): List<Session> {
        val first = newSession()
        return listOf(first) + (2..count).map { cohortSession(first, week = it) }
    }

    private fun cohortSession(
        sameCohortAs: Session,
        week: Int,
    ): Session {
        val start = Instant.parse("2026-10-10T10:00:00Z").plus(Duration.ofDays(7L * (week - 1)))
        return sessionPort.save(
            Session(
                cohortId = sameCohortAs.cohortId,
                date = start,
                week = week,
                place = "온라인",
                eventName = "첨부 통합 테스트",
                attendancePolicy =
                    AttendancePolicy(
                        attendanceStart = start,
                        lateStart = start.plus(Duration.ofMinutes(10)),
                        absentStart = start.plus(Duration.ofMinutes(30)),
                        attendanceCode = "4321",
                    ),
            ),
        )
    }

    private fun reviewVersion(
        session: Session,
        member: MemberId,
    ): String = queryService.getSessionAbsenceReasons(requireNotNull(session.id)).reasons.single { it.memberId == member.value }.reviewVersion

    @Test
    fun `승인과 마감 배치가 동시에 실행돼도 인정결석이 남고 검토 중 미출석은 자동 결석이 된다`() {
        val session = newSession()
        val (reviewed, pending) = List(2) { newMember() }
        listOf(reviewed, pending).forEach {
            attendancePort.save(Attendance(sessionId = session.id!!, memberId = it, status = AttendanceStatus.PENDING))
            submitWithEvidence(session, it, FAMILY_WEDDING)
        }
        val results =
            runConcurrently(3) { index ->
                if (index == 0) {
                    attendanceCommand.closeExpiredAttendances(session.id!!, session.attendancePolicy.absentStart)
                } else {
                    review(session, reviewed, true)
                }
            }
        assertThat(results).allMatch { it.isSuccess }
        assertThat(reasonStatus(session, reviewed)).isEqualTo("APPROVED")
        assertThat(attendanceStatus(session, reviewed)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(reasonStatus(session, pending)).isEqualTo("PENDING")
        assertThat(attendanceRow(session, pending)).isEqualTo(Triple("ABSENT", false, true))
        review(session, pending, true)
        assertThat(attendanceStatus(session, pending)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        assertThat(attendanceCommand.closeExpiredAttendances(session.id!!, session.attendancePolicy.absentStart)).isZero()
    }

    @Test
    fun `승인과 반려가 동시에 도착하면 한 결정만 반영된다`() {
        val session = newSession()
        val member = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))
        submitWithEvidence(session, member, FAMILY_WEDDING)
        val results = runConcurrently(2) { index -> review(session, member, index == 0) }
        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.single { it.isFailure }.exceptionOrNull()).isInstanceOf(BusinessException::class.java)
        if (results.first().isSuccess) {
            assertThat(reasonStatus(session, member)).isEqualTo("APPROVED")
            assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
        } else {
            assertThat(reasonStatus(session, member)).isEqualTo("REJECTED")
            assertThat(attendanceStatus(session, member)).isEqualTo(AttendanceStatus.ABSENT)
        }
    }

    @Test
    fun `검토 대기 진입과 심사 결과마다 커밋된 알림 이벤트가 한 번만 발생한다`() {
        val session = newSession()
        val member = newMember()
        attendancePort.save(Attendance(sessionId = session.id!!, memberId = member, status = AttendanceStatus.ABSENT))
        submitWithEvidence(session, member, FAMILY_WEDDING)
        submit(session, member, FAMILY_WEDDING, null)
        update(session, member, CODING_TEST, null)
        review(session, member, false)
        review(session, member, false)
        update(session, member, FAMILY_FUNERAL, null)
        submit(session, member, FAMILY_FUNERAL, null)
        TransactionTemplate(transactionManager).executeWithoutResult { tx ->
            review(session, member, true)
            tx.setRollbackOnly()
        }
        assertThat(reasonStatus(session, member)).isEqualTo("PENDING")
        assertThat(events.reviews.filter { it.memberId == member }.map { it.approved }).containsExactly(false)
        assertThat(runConcurrently(2) { review(session, member, true) }).allMatch { it.isSuccess }
        assertThat(events.submissions.filter { it.memberId == member }.map { it.sessionId })
            .containsExactly(session.id, session.id)
        assertThat(events.reviews.filter { it.memberId == member }.map { it.approved }).containsExactly(false, true)
    }

    @Test
    fun `같은 기수의 활성 운영진과 코어만 수신하고 비대상자와 공유하는 기기는 제외한다`() {
        val cohort = newSession().cohortId
        val otherCohort = newSession().cohortId
        // 이 테스트는 역할 조회 조건별로 회원 행을 직접 넣는다.
        val (organizer, core, graduate, deeper, inactive) = List(5) { newMember(insertRow = false) }
        val legacyOrganizer = newMember(insertRow = false)
        val suspendedCore = newMember(insertRow = false)
        jdbcTemplate.update("update cohorts set is_active = true where cohort_id = ?", cohort.value)
        val staffRole = 901
        val coreRole = 902
        jdbcTemplate.update("insert into roles (role_id, name) values (?, 'ORGANIZER'), (?, 'CORE')", staffRole, coreRole)
        listOf(organizer, core, graduate, deeper, inactive, legacyOrganizer, suspendedCore).forEach { member ->
            jdbcTemplate.update(
                "insert into members (member_id, name, signup_email, part, status, created_at) values (?, '디퍼', ?, 'SERVER', ?, now(6))",
                member.value,
                "${member.value}@example.test",
                if (member == inactive) "INACTIVE" else "ACTIVE",
            )
            jdbcTemplate.update(
                "insert into member_cohorts (member_id, cohort_id) values (?, ?)",
                member.value,
                if (member == graduate) otherCohort.value else cohort.value,
            )
        }
        listOf(organizer to staffRole, organizer to coreRole, core to coreRole, graduate to staffRole, inactive to coreRole)
            .forEach { (member, role) ->
                jdbcTemplate.update(
                    "insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, ?, now(6))",
                    member.value,
                    role,
                    if (member == graduate) otherCohort.value else cohort.value,
                )
            }
        listOf(legacyOrganizer to staffRole, suspendedCore to coreRole, graduate to coreRole).forEach { (member, role) ->
            jdbcTemplate.update(
                "insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, null, now(6))",
                member.value,
                role,
            )
        }
        jdbcTemplate.update(
            """
            insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at)
            select member_id, cohort_id, if(member_id = ?, 'SUSPENDED', 'ACTIVE'), now(6), now(6)
            from member_cohorts where cohort_id in (?, ?)
            """.trimIndent(),
            suspendedCore.value,
            cohort.value,
            otherCohort.value,
        )
        val recipients = memberRoles.findAttendanceStaffIds(cohort)
        assertThat(recipients).containsExactlyInAnyOrder(organizer, core, legacyOrganizer)

        listOf(organizer to "staff", core to "staff", core to "core-only", core to "mixed", deeper to "mixed").forEach { (member, token) ->
            jdbcTemplate.update("insert into notification_tokens (member_id, token, created_at) values (?, ?, now(6))", member.value, token)
        }
        assertThat(notifications.findTokensForRecipients(recipients)).containsExactlyInAnyOrder("staff", "core-only")
        assertThat(notifications.findTokensForRecipients(listOf(core))).containsExactly("core-only")
    }

    private fun review(
        session: Session,
        member: MemberId,
        approved: Boolean,
    ) = commandService.reviewAbsenceReason(AbsenceReasonReviewCommand(session.id!!, member, approved))

    @Test
    fun `운영진 목록은 사유서별 imageIds 와 파일명을 순서대로, 없으면 빈 목록으로 준다`() {
        val session = newSession()
        val (withImages, withoutImages) = List(2) { newMember() }
        val a = newImage(withImages, fileName = "진단서.jpg")
        val b = newImage(withImages)
        submit(session, withImages, BUSINESS_TRIP, listOf(b, a))
        insertLegacyReason(session, withoutImages, "증빙 필수화 전 사유", "PENDING")

        val items = queryService.getSessionAbsenceReasons(session.id!!).reasons.associateBy { it.memberId }

        assertThat(items.getValue(withImages.value).imageIds).containsExactly(b.value, a.value)
        assertThat(items.getValue(withImages.value).images)
            .containsExactly(AbsenceReasonImageInfo(b.value, null), AbsenceReasonImageInfo(a.value, "진단서.jpg"))
        assertThat(items.getValue(withoutImages.value).imageIds).isEmpty()
        assertThat(items.getValue(withoutImages.value).images).isEmpty()
    }

    @Test
    fun `내 사유서는 첨부 이미지 파일명을 순서대로 준다`() {
        val session = newSession()
        val member = newMember()
        val a = newImage(member, fileName = "진단서.jpg")
        val b = newImage(member)
        submit(session, member, BUSINESS_TRIP, listOf(a, b))

        assertThat(queryService.getMyAbsenceReason(session.id!!, member)!!.images)
            .containsExactly(AbsenceReasonImageInfo(a.value, "진단서.jpg"), AbsenceReasonImageInfo(b.value, null))
    }

    private fun submit(
        session: Session,
        memberId: MemberId,
        contents: String,
        imageIds: List<ImageId>?,
    ) = commandService.submitAbsenceReason(AbsenceReportCreateCommand(session.id!!, memberId, contents, imageIds))

    private fun submitWithEvidence(
        session: Session,
        memberId: MemberId,
        contents: String,
        contentSha256: String? = null,
    ) = submit(session, memberId, contents, listOf(newImage(memberId, contentSha256 = contentSha256)))

    private fun Throwable.hasCode(code: AttendanceExceptionCode): Boolean = this is BusinessException && getCode() == code

    /** 증빙 필수화 전에 첨부 없이 저장된 사유서. */
    private fun insertLegacyReason(
        session: Session,
        memberId: MemberId,
        contents: String,
        status: String,
    ) {
        jdbcTemplate.update(
            "insert into absence_reasons (session_id, member_id, contents, status, created_at) values (?, ?, ?, ?, ?)",
            session.id!!.value,
            memberId.value,
            contents,
            status,
            Timestamp.from(Instant.now()),
        )
    }

    private fun update(
        session: Session,
        memberId: MemberId,
        contents: String,
        imageIds: List<ImageId>?,
    ) = commandService.updateAbsenceReason(AbsenceReportUpdateCommand(session.id!!, memberId, contents, imageIds))

    private fun attendanceStatus(
        session: Session,
        memberId: MemberId,
    ): AttendanceStatus = attendancePort.findAttendanceBy(session.id!!.value, memberId.value)!!.status

    /** status, 운영진 변경 표시(updated_at) 유무, 자동 결석 표지(auto_absent_at) 유무 */
    private fun attendanceRow(
        session: Session,
        memberId: MemberId,
    ): Triple<String, Boolean, Boolean> =
        jdbcTemplate.queryForObject(
            "select status, updated_at, auto_absent_at from attendances where session_id = ? and member_id = ? and deleted_at is null",
            { rs, _ -> Triple(rs.getString(1), rs.getTimestamp(2) != null, rs.getTimestamp(3) != null) },
            session.id!!.value,
            memberId.value,
        )!!

    private fun reasonStatus(
        session: Session,
        memberId: MemberId,
    ): String =
        jdbcTemplate.queryForObject(
            "select status from absence_reasons where session_id = ? and member_id = ?",
            String::class.java,
            session.id!!.value,
            memberId.value,
        )!!

    private fun myImageIds(
        session: Session,
        memberId: MemberId,
    ): List<Long> = queryService.getMyAbsenceReason(session.id!!, memberId)!!.imageIds

    /** 심사는 회원 행을 잠그므로 회원 행을 만들고, 제출 알림에 쓰는 조회는 흉내 낸다. */
    private fun newMember(insertRow: Boolean = true): MemberId {
        val memberId = MemberId(ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L))
        given(memberQueryUseCase.getMemberById(memberId))
            .willReturn(Member(id = memberId, name = "디퍼", signupEmail = "${memberId.value}@it.test", status = MemberStatus.ACTIVE))
        if (!insertRow) return memberId
        jdbcTemplate.update(
            "insert into members (member_id, name, signup_email, status, created_at) values (?, '디퍼', ?, 'ACTIVE', now(6))",
            memberId.value,
            "${memberId.value}@it.test",
        )
        return memberId
    }

    private fun newImage(
        owner: MemberId,
        fileName: String? = null,
        contentSha256: String? = null,
    ): ImageId {
        val bytes = UUID.randomUUID().toString().toByteArray()
        // 이미지 행은 업로드 완료로만 만들어지고 entity 모듈은 이 모듈 컴파일 경로에 없으므로 행을 직접 넣는다.
        val objectKey = Image.OBJECT_KEY_PREFIX + UUID.randomUUID()
        val keyHolder = GeneratedKeyHolder()
        jdbcTemplate.update({ connection ->
            connection
                .prepareStatement(
                    "insert into images (owner_member_id, object_key, content_type, size_bytes, created_at, original_file_name, " +
                        "content_sha256) values (?, ?, ?, ?, ?, ?, ?)",
                    arrayOf("image_id"),
                ).apply {
                    setLong(1, owner.value)
                    setString(2, objectKey)
                    setString(3, ImageContentType.PNG.mimeType)
                    setLong(4, bytes.size.toLong())
                    setTimestamp(5, Timestamp.from(Instant.now()))
                    setString(6, fileName)
                    setString(7, contentSha256)
                }
        }, keyHolder)
        storage.put(objectKey, bytes)
        return ImageId(keyHolder.key!!.toLong())
    }

    private fun newSession(start: Instant = Instant.parse("2026-10-10T10:00:00Z")): Session {
        val cohortId = cohortPort.save(Cohort(value = "it583-" + UUID.randomUUID().toString().substring(0, 8))).id!!
        return sessionPort.save(
            Session(
                cohortId = cohortId,
                date = start,
                week = 1,
                place = "온라인",
                eventName = "첨부 통합 테스트",
                attendancePolicy =
                    AttendancePolicy(
                        attendanceStart = start,
                        lateStart = start.plus(Duration.ofMinutes(10)),
                        absentStart = start.plus(Duration.ofMinutes(30)),
                        attendanceCode = "4321",
                    ),
            ),
        )
    }

    private fun reasonCount(memberId: MemberId): Int = jdbcTemplate.queryForObject("select count(*) from absence_reasons where member_id = ?", Int::class.javaObjectType, memberId.value)!!

    private fun linkCount(imageId: ImageId): Int = jdbcTemplate.queryForObject("select count(*) from absence_reason_images where image_id = ?", Int::class.javaObjectType, imageId.value)!!

    private fun <T> runConcurrently(
        count: Int,
        task: (Int) -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(count)
        try {
            val futures =
                (0 until count).map { index ->
                    pool.submit(
                        Callable {
                            ready.countDown()
                            start.await()
                            runCatching { task(index) }
                        },
                    )
                }
            ready.await()
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}

/** 실제 트랜잭션 경계에서 전달된 이벤트만 관찰한다. */
class CommittedAbsenceReasonEvents {
    val submissions = CopyOnWriteArrayList<AbsenceReasonSubmittedEvent>()
    val reviews = CopyOnWriteArrayList<AbsenceReasonReviewedEvent>()

    @TransactionalEventListener
    fun onSubmitted(event: AbsenceReasonSubmittedEvent) {
        submissions.add(event)
    }

    @TransactionalEventListener
    fun onReviewed(event: AbsenceReasonReviewedEvent) {
        reviews.add(event)
    }
}

private val CODING_TEST = AbsenceReasonType.CODING_TEST_JOB.label
private val BUSINESS_TRIP = AbsenceReasonType.BUSINESS_TRIP.label
private val FAMILY_WEDDING = AbsenceReasonType.FAMILY_WEDDING.label
private val FAMILY_FUNERAL = AbsenceReasonType.FAMILY_FUNERAL.label
private val MARRIAGE_MEETING = AbsenceReasonType.MARRIAGE_MEETING.label
private val LABELS = AbsenceReasonType.entries.map { it.label }
