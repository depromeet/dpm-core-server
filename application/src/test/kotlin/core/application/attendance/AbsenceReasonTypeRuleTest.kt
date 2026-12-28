package core.application.attendance

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import core.application.attendance.presentation.request.AbsenceReasonReviewRequest
import core.application.attendance.presentation.request.AbsenceReasonReviewV3Request
import core.application.attendance.presentation.response.AbsenceReasonReviewResponse
import core.application.attendance.presentation.response.LateAllowanceUsage
import core.application.attendance.presentation.response.ReReviewCandidate
import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.vo.AbsenceReasonId
import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant

class AbsenceReasonTypeRuleTest {
    @Test
    fun `앱 선택지와 정확히 같은 내용만 유형으로 분류한다`() {
        assertThat(AbsenceReasonType.entries.map { it.label }).containsExactly(
            "코딩 테스트·취업 활동",
            "회사 출장·워크숍",
            "가족 결혼",
            "가족 장례",
            "본인 상견례",
        )
        AbsenceReasonType.entries.forEach { assertThat(AbsenceReasonType.fromLabel(it.label)).isEqualTo(it) }
        listOf("코딩 테스트", "가족 결혼 ", "회사 출장", "아파서 병원 다녀옴", "").forEach {
            assertThat(AbsenceReasonType.fromLabel(it)).isNull()
        }
    }

    @ParameterizedTest
    @CsvSource(
        "CODING_TEST_JOB, 0, LATE_ALLOWANCE, LATE",
        "CODING_TEST_JOB, 1, LATE_ALLOWANCE, LATE",
        "BUSINESS_TRIP, 2, LIMIT_EXCEEDED_ABSENT, ABSENT",
        "BUSINESS_TRIP, 5, LIMIT_EXCEEDED_ABSENT, ABSENT",
        "FAMILY_WEDDING, 2, EXCUSED, EXCUSED_ABSENT",
        "FAMILY_FUNERAL, 0, EXCUSED, EXCUSED_ABSENT",
        "MARRIAGE_MEETING, 9, EXCUSED, EXCUSED_ABSENT",
    )
    fun `승인 결과는 유형과 다른 승인의 지각 인정 사용 횟수로 정한다`(
        type: AbsenceReasonType,
        used: Int,
        outcome: AbsenceReasonReviewOutcome,
        attendance: AttendanceStatus,
    ) {
        assertThat(AbsenceReasonReviewOutcome.of(type, used)).isEqualTo(outcome)
        assertThat(outcome.attendanceStatus).isEqualTo(attendance)
    }

    @ParameterizedTest
    @CsvSource(
        "BUSINESS_TRIP, PRESENT, false",
        "CODING_TEST_JOB, PRESENT, false",
        "BUSINESS_TRIP, LATE, false",
        "FAMILY_WEDDING, PRESENT, true",
        "FAMILY_FUNERAL, LATE, true",
        "BUSINESS_TRIP, EARLY_LEAVE, false",
        "CODING_TEST_JOB, EARLY_LEAVE, false",
        "BUSINESS_TRIP, LATE_AND_EARLY_LEAVE, false",
        "FAMILY_WEDDING, EARLY_LEAVE, true",
        "FAMILY_FUNERAL, LATE_AND_EARLY_LEAVE, true",
        "BUSINESS_TRIP, ABSENT, true",
        "BUSINESS_TRIP, EXCUSED_ABSENT, true",
        "BUSINESS_TRIP, PENDING, true",
        "BUSINESS_TRIP, , false",
        "FAMILY_WEDDING, , false",
    )
    fun `이미 참여한 세션은 지각 인정 유형으로 승인할 수 없고 출석을 알 수 없으면 어떤 유형도 승인할 수 없다`(
        type: AbsenceReasonType,
        current: AttendanceStatus?,
        approvable: Boolean,
    ) {
        val reason = reason(type.label)
        assertThat(reason.canApproveAs(type, current)).isEqualTo(approvable)

        // 한도 초과 결석은 지각 인정을 쓴 승인이 아니므로 똑같이 막는다.
        reason.approve(type, AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT, Instant.EPOCH)
        assertThat(reason.canApproveAs(type, current)).isEqualTo(approvable)
    }

    @Test
    fun `이미 지각 인정으로 승인된 사유서는 지각이거나 조퇴가 더해져도 다시 심사할 수 있다`() {
        val reason = reason("회사 출장·워크숍")
        reason.approve(AbsenceReasonType.BUSINESS_TRIP, AbsenceReasonReviewOutcome.LATE_ALLOWANCE, Instant.EPOCH)
        assertThat(reason.canApproveAs(AbsenceReasonType.BUSINESS_TRIP, AttendanceStatus.LATE)).isTrue()
        assertThat(reason.canApproveAs(AbsenceReasonType.BUSINESS_TRIP, AttendanceStatus.LATE_AND_EARLY_LEAVE)).isTrue()
    }

    @Test
    fun `재심사해도 처음 승인 시각을 유지하고 반려·재제출하면 결과와 승인 시각을 지운다`() {
        val reason = reason("회사 출장·워크숍")
        val first = Instant.parse("2026-11-01T00:00:00Z")
        reason.approve(AbsenceReasonType.BUSINESS_TRIP, AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT, first)
        reason.approve(AbsenceReasonType.BUSINESS_TRIP, AbsenceReasonReviewOutcome.LATE_ALLOWANCE, first.plusSeconds(60))

        assertThat(reason.approvedAt).isEqualTo(first)
        assertThat(reason.usesLateAllowance).isTrue()

        reason.reject()
        assertThat(reason.reviewOutcome).isNull()
        assertThat(reason.approvedAt).isNull()
        assertThat(reason.usesLateAllowance).isFalse()
        assertThat(reason.reasonType).isEqualTo(AbsenceReasonType.BUSINESS_TRIP)

        reason.resubmit("가족 장례")
        assertThat(reason.status).isEqualTo(AbsenceReasonStatus.PENDING)
        assertThat(reason.reasonType).isEqualTo(AbsenceReasonType.FAMILY_FUNERAL)
    }

    @Test
    fun `자유 입력 사유서는 운영진이 정한 유형을 원문을 그대로 다시 낼 때만 유지한다`() {
        val reason = reason("예전 자유 사유")
        assertThat(reason.effectiveReasonType).isNull()
        reason.approve(AbsenceReasonType.FAMILY_WEDDING, AbsenceReasonReviewOutcome.EXCUSED, Instant.EPOCH)
        reason.reject()

        reason.resubmit("예전 자유 사유")
        assertThat(reason.effectiveReasonType).isEqualTo(AbsenceReasonType.FAMILY_WEDDING)

        reason.resubmit("코딩 테스트·취업 활동")
        assertThat(reason.effectiveReasonType).isEqualTo(AbsenceReasonType.CODING_TEST_JOB)
    }

    @Test
    fun `내용이 선택지 문구면 저장된 유형보다 문구의 유형을 쓰고 자유 입력에만 저장된 유형을 쓴다`() {
        // 이전 버전 앱이 유형을 지우지 않고 내용만 바꾼 상황
        val labelChanged = reason(contents = "가족 결혼", type = AbsenceReasonType.BUSINESS_TRIP)
        assertThat(labelChanged.effectiveReasonType).isEqualTo(AbsenceReasonType.FAMILY_WEDDING)

        val freeText = reason(contents = "예전 자유 사유", type = AbsenceReasonType.BUSINESS_TRIP)
        assertThat(freeText.effectiveReasonType).isEqualTo(AbsenceReasonType.BUSINESS_TRIP)
        assertThat(reason(contents = "예전 자유 사유", type = null).effectiveReasonType).isNull()
    }

    @Test
    fun `v2 심사 요청은 기존 형식을 유지하고 v3 는 버전을 필수로 받는다`() {
        val mapper = jacksonObjectMapper()
        val legacy = mapper.readValue<AbsenceReasonReviewRequest>("""{"approved":true}""")
        assertThat(legacy.expectedReviewVersion).isNull()
        assertThat(AbsenceReasonReviewRequest::class.java.declaredFields.map { it.name })
            .doesNotContain("reasonType", "expectedAttendanceStatus")

        assertThatThrownBy { mapper.readValue<AbsenceReasonReviewV3Request>("""{"approved":true}""") }
            .isInstanceOf(Exception::class.java)
        val minimal = mapper.readValue<AbsenceReasonReviewV3Request>("""{"approved":true,"expectedReviewVersion":"1:PENDING:x"}""")
        assertThat(minimal.reasonType).isNull()
        assertThat(minimal.expectedAttendanceStatus).isNull()

        val typed =
            mapper.readValue<AbsenceReasonReviewV3Request>(
                """{"approved":true,"expectedReviewVersion":"1:PENDING:x","reasonType":"FAMILY_WEDDING","expectedAttendanceStatus":"EXCUSED_ABSENT"}""",
            )
        assertThat(typed.reasonType).isEqualTo(AbsenceReasonType.FAMILY_WEDDING)
        assertThat(typed.expectedAttendanceStatus).isEqualTo(AttendanceStatus.EXCUSED_ABSENT)
    }

    @Test
    fun `심사 응답은 결과, 사용 현황, 재심사 후보 필드를 그대로 내보낸다`() {
        val response =
            AbsenceReasonReviewResponse(
                changed = true,
                status = "REJECTED",
                reasonType = AbsenceReasonType.CODING_TEST_JOB,
                reviewOutcome = null,
                reviewVersion = "1:REJECTED:2026-11-28T06:00:00Z",
                lateAllowance = LateAllowanceUsage(1, 2),
                freedLateAllowance = 1,
                reReviewCandidates =
                    listOf(
                        ReReviewCandidate(
                            sessionId = 15,
                            week = 6,
                            memberId = 34,
                            memberName = "디퍼",
                            contents = "회사 출장·워크숍",
                            reasonType = AbsenceReasonType.BUSINESS_TRIP,
                            reviewOutcome = AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT,
                            attendanceStatus = "ABSENT",
                            approvedAt = null,
                            reviewVersion = "2:APPROVED:2026-11-21T06:00:00Z",
                        ),
                    ),
            )

        val json = jacksonObjectMapper().valueToTree<com.fasterxml.jackson.databind.JsonNode>(response)

        assertThat(json.fieldNames().asSequence().toList()).containsExactly(
            "changed",
            "status",
            "reasonType",
            "reviewOutcome",
            "reviewVersion",
            "lateAllowance",
            "freedLateAllowance",
            "reReviewCandidates",
        )
        assertThat(json["lateAllowance"].toString()).isEqualTo("""{"used":1,"limit":2}""")
        assertThat(json["reReviewCandidates"][0].fieldNames().asSequence().toList()).containsExactly(
            "sessionId",
            "week",
            "memberId",
            "memberName",
            "contents",
            "reasonType",
            "reviewOutcome",
            "attendanceStatus",
            "approvedAt",
            "reviewVersion",
        )
    }

    private fun reason(
        contents: String,
        type: AbsenceReasonType? = AbsenceReasonType.fromLabel(contents),
    ) = AbsenceReason(
        id = AbsenceReasonId(1),
        sessionId = SessionId(1),
        memberId = MemberId(1),
        contents = contents,
        status = AbsenceReasonStatus.PENDING,
        createdAt = Instant.EPOCH,
        reasonType = type,
    )
}
