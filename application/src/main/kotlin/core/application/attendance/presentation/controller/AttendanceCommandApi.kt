package core.application.attendance.presentation.controller

import core.application.attendance.presentation.request.AbsenceReasonReviewRequest
import core.application.attendance.presentation.request.AbsenceReasonReviewV3Request
import core.application.attendance.presentation.request.AbsenceReportCreateRequest
import core.application.attendance.presentation.request.AbsenceReportUpdateRequest
import core.application.attendance.presentation.request.AttendanceRecordRequest
import core.application.attendance.presentation.request.AttendanceStatusBulkUpdateRequest
import core.application.attendance.presentation.request.AttendanceStatusBulkUpdateV2Request
import core.application.attendance.presentation.request.AttendanceStatusUpdateRequest
import core.application.attendance.presentation.request.AttendanceStatusUpdateV2Request
import core.application.attendance.presentation.response.AbsenceReasonReviewResponse
import core.application.attendance.presentation.response.AttendanceRecordSuccessResponse
import core.application.attendance.presentation.response.AttendanceResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.parameters.RequestBody
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Attendance Mutation", description = "출석 추가/변경 API")
interface AttendanceCommandApi {
    @Operation(
        summary = "세션 출석",
        description =
            "서버가 요청을 받은 시각으로 출석을 판정합니다. 인증 시작부터 PRESENT, 지각 시작부터 LATE 이며 " +
                "지각 인정 마감부터 세션 당일 19:00(KST) 직전까지 유효한 코드를 입력하면 ABSENT로 집계하고 피드백 참여 자격을 부여합니다. " +
                "마감 전에 접수된 요청은 자동 결석보다 늦게 저장돼도 정상 판정으로 저장됩니다. " +
                "운영진(ORGANIZER/CORE/MASTER)은 출석 인증을 할 수 없습니다(ATTENDANCE-403-01).",
        requestBody =
            RequestBody(
                description = "출석 생성 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceRecordRequest::class),
                        examples = [
                            ExampleObject(
                                name = "출석 생성 요청 예시",
                                value = """
                                {
                                    "attendanceCode": "3824"
                                }
                            """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "ABSENT도 등록 성공입니다. 결석 횟수에는 포함되지만 피드백을 작성할 수 있습니다.",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceRecordSuccessResponse::class),
                        examples = [
                            ExampleObject(
                                name = "지각 마감 후 참여 등록 성공",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "GLOBAL-200-01",
                                        "data": {
                                            "attendanceStatus": "ABSENT",
                                            "attendedAt": "2026-11-07T18:59:59"
                                        }
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "출석 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "GLOBAL-200-01",
                                        "data": {
                                            "attendanceStatus": "PRESENT",
                                            "attendedAt": "2025-08-02T14:00:00.000000"
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
            ApiResponse(
                responseCode = "400",
                description =
                    "SESSION-400-02 코드 불일치, SESSION-400-03 너무 이름, SESSION-400-04 이미 출석, " +
                        "SESSION-400-06 인증 마감, SESSION-400-07 운영진이 상태 확정",
            ),
            ApiResponse(
                responseCode = "403",
                description = "ATTENDANCE-403-01 운영진은 출석 인증 불가",
            ),
        ],
    )
    fun createAttendance(
        sessionId: SessionId,
        memberId: MemberId,
        request: AttendanceRecordRequest,
    ): CustomResponse<AttendanceResponse>

    @Operation(
        summary = "출석 상태 갱신",
        description =
            "출석 상태를 갱신합니다. " +
                "v2(PATCH /v2/sessions/{sessionId}/attendances/{memberId})로 옮겨 주세요. v1은 정정(correction) 없이 처리합니다. " +
                "attendanceStatus 는 $ATTENDANCE_STATUS_VALUES 중 하나이며 " +
                "그 밖의 값은 400(GLOBAL-400-01)입니다. " +
                "수정 시 기존 출석 인증 시각을 지우고(조퇴·지각+조퇴는 남김) 명단에서 isManuallyUpdated로 표시합니다. " +
                "승인된 사유서가 있으면 승인 결과가 반영한 출석(인정결석·지각·한도 초과 결석)과 같은 상태만 허용하고, " +
                "다른 상태는 사유서 심사에서 정정하세요(ATTENDANCE-409-04).",
        requestBody =
            RequestBody(
                description = "출석 상태 갱신 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceStatusUpdateRequest::class),
                        examples = [
                            ExampleObject(
                                name = "출석 상태 갱신 요청 예시",
                                value = """
                                    {
                                        "attendanceStatus": "LATE"
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "출석 상태 갱신 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "409",
                description = "$APPROVED_REASON_CONFLICT_DESCRIPTION\n\n$V1_LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateAttendance(
        sessionId: SessionId,
        memberId: MemberId,
        request: AttendanceStatusUpdateRequest,
    ): CustomResponse<Void>

    @Operation(
        summary = "출석 상태 갱신 v2 (조퇴·정정)",
        description = ATTENDANCE_STATUS_V2_DESCRIPTION,
        requestBody =
            RequestBody(
                description = "출석 상태 갱신 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceStatusUpdateV2Request::class),
                        examples = [
                            ExampleObject(
                                name = "지각한 회원의 조퇴 기록(합치기)",
                                value = """
                                    {
                                        "attendanceStatus": "LATE_AND_EARLY_LEAVE"
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "지각으로 잘못 입력한 기록을 조퇴로 정정",
                                value = """
                                    {
                                        "attendanceStatus": "EARLY_LEAVE",
                                        "correction": true
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "출석 상태 갱신 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "409",
                description = "$APPROVED_REASON_CONFLICT_DESCRIPTION\n\n$LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateAttendanceV2(
        sessionId: SessionId,
        memberId: MemberId,
        request: AttendanceStatusUpdateV2Request,
    ): CustomResponse<Void>

    @Operation(
        summary = "출석 상태 일괄 갱신",
        description =
            "여러 명 멤버의 출석 상태를 한 번에 갱신합니다. " +
                "v2(PATCH /v2/sessions/{sessionId}/attendances/bulk)로 옮겨 주세요. v1은 정정(correction) 없이 처리합니다. " +
                "attendanceStatus 는 $ATTENDANCE_STATUS_VALUES 중 하나이며 " +
                "그 밖의 값은 400(GLOBAL-400-01)입니다. " +
                "출석 기록이 없는 대상이나 승인된 사유서와 충돌하는 대상이 있으면 아무것도 바꾸지 않습니다.",
        requestBody =
            RequestBody(
                description = "출석 상태 일괄 갱신 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceStatusBulkUpdateRequest::class),
                        examples = [
                            ExampleObject(
                                name = "출석 상태 일괄 갱신 요청 예시",
                                value = """
                                    {
                                        "attendanceStatus": "LATE",
                                        "memberIds": [1, 2, 3, 4, 5]
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "출석 상태 일괄 갱신 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "409",
                description = "$APPROVED_REASON_CONFLICT_DESCRIPTION\n\n$V1_LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateAttendanceBulk(
        sessionId: SessionId,
        request: AttendanceStatusBulkUpdateRequest,
    ): CustomResponse<Void>

    @Operation(
        summary = "출석 상태 일괄 갱신 v2 (조퇴·정정)",
        description =
            "여러 명 멤버의 출석 상태를 한 번에 갱신합니다. 출석 기록이 없는 대상, 승인된 사유서와 충돌하는 대상, " +
                "정정 없이 기존 지각·조퇴가 사라지는 대상이 하나라도 있으면 아무것도 바꾸지 않습니다. " +
                ATTENDANCE_STATUS_V2_DESCRIPTION,
        requestBody =
            RequestBody(
                description = "출석 상태 일괄 갱신 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AttendanceStatusBulkUpdateV2Request::class),
                        examples = [
                            ExampleObject(
                                name = "출석 상태 일괄 갱신 요청 예시",
                                value = """
                                    {
                                        "attendanceStatus": "EARLY_LEAVE",
                                        "memberIds": [1, 2, 3],
                                        "correction": false
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "출석 상태 일괄 갱신 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "404",
                description = "ATTENDANCE-404-01 대상 중 출석 기록이 없는 멤버가 있음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "$APPROVED_REASON_CONFLICT_DESCRIPTION\n\n$LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateAttendanceBulkV2(
        sessionId: SessionId,
        request: AttendanceStatusBulkUpdateV2Request,
    ): CustomResponse<Void>

    @Operation(
        summary = "결석 사유 제출",
        description =
            "결석 사유서를 검토 대기(PENDING)로 제출합니다. 출석 상태는 유지됩니다. " +
                "검토 대기·반려 사유서는 재제출할 수 있습니다. " +
                "처음 제출하거나 반려 후 다시 제출하면 해당 기수 운영진과 코어에게 ABSENCE_REASON_SUBMITTED 푸시를 보냅니다. " +
                "푸시 데이터의 sessionId와 memberId로 사유서를 찾을 수 있습니다. 검토 대기 중 내용을 고칠 때는 다시 보내지 않습니다. " +
                ABSENCE_REASON_IMAGE_FLOW,
        requestBody =
            RequestBody(
                description = "결석 사유 제출 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AbsenceReportCreateRequest::class),
                        examples = [
                            ExampleObject(
                                name = "이미지 첨부",
                                value = """
                                    {
                                        "contents": "가족 결혼",
                                        "imageIds": [12, 15]
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "반려된 사유서 재제출(기존 첨부 유지, 첨부가 없으면 400)",
                                value = """
                                    {
                                        "contents": "가족 결혼"
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "결석 사유 제출 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(responseCode = "400", description = ABSENCE_REASON_400_DESCRIPTION),
            ApiResponse(responseCode = "404", description = "SESSION-404-01 세션 없음"),
            ApiResponse(
                responseCode = "409",
                description = "ATTENDANCE-409-02 다른 사유서에 첨부된 이미지, ATTENDANCE-409-03 이미 승인된 사유서",
            ),
        ],
    )
    fun createAbsenceReport(
        sessionId: SessionId,
        memberId: MemberId,
        request: AbsenceReportCreateRequest,
    ): CustomResponse<Void>

    @Operation(
        summary = "결석 사유 수정",
        description =
            "본인의 검토 대기·반려 사유서를 수정하면 검토 대기(PENDING)가 됩니다. 출석 상태는 유지됩니다. " +
                ABSENCE_REASON_IMAGE_FLOW,
        requestBody =
            RequestBody(
                description = "결석 사유 수정 요청",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AbsenceReportUpdateRequest::class),
                        examples = [
                            ExampleObject(
                                name = "첨부 순서 변경/교체",
                                value = """
                                    {
                                        "contents": "코딩 테스트·취업 활동",
                                        "imageIds": [15, 12]
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "내용만 수정(기존 첨부 유지)",
                                value = """
                                    {
                                        "contents": "코딩 테스트·취업 활동"
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "결석 사유 수정 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(responseCode = "400", description = ABSENCE_REASON_400_DESCRIPTION),
            ApiResponse(
                responseCode = "404",
                description = "SESSION-404-01 세션 없음(삭제된 세션 포함), ATTENDANCE-404-02 제출한 결석 사유서가 존재하지 않음",
            ),
            ApiResponse(
                responseCode = "409",
                description = "ATTENDANCE-409-02 다른 사유서에 첨부된 이미지, ATTENDANCE-409-03 이미 승인된 사유서",
            ),
        ],
    )
    fun updateAbsenceReport(
        sessionId: SessionId,
        memberId: MemberId,
        request: AbsenceReportUpdateRequest,
    ): CustomResponse<Void>

    @Operation(
        summary = "결석 사유 삭제",
        description =
            "본인의 검토 대기·반려 사유서를 삭제합니다. 출석 상태는 유지됩니다. " +
                "첨부만 해제되며 이미지는 남아 다른 사유서에 다시 첨부할 수 있습니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "결석 사유 삭제 성공",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "404",
                description = "제출한 결석 사유서가 존재하지 않음",
            ),
            ApiResponse(responseCode = "409", description = "ATTENDANCE-409-03 이미 승인된 사유서"),
        ],
    )
    fun deleteAbsenceReport(
        sessionId: SessionId,
        memberId: MemberId,
    ): CustomResponse<Void>

    @Operation(
        summary = "결석 사유 검토·정정 (운영진)",
        description =
            "승인 결과는 사유 유형으로 정합니다. 가족 결혼·가족 장례·본인 상견례는 인정결석(EXCUSED_ABSENT), " +
                "코딩 테스트·취업 활동과 회사 출장·워크숍은 같은 기수에서 운영진 승인 완료 순서로 합산 2회까지 지각(LATE), " +
                "이후는 결석(ABSENT, 한도 초과)입니다. 반려·인정결석·한도 초과·일반 지각은 사용 횟수에 넣지 않습니다. " +
                "최초 반려 시 기존 출석 상태를 유지합니다. " +
                "최초 심사와 정정 모두 사유서 조회 응답의 reviewVersion을 expectedReviewVersion에 넣으세요(필수). " +
                "승인된 사유서에 버전과 함께 승인을 다시 요청하면 결과를 다시 계산하고, 같으면 아무것도 바꾸지 않습니다(changed=false). " +
                "규정 도입 전에 승인된 사유서(reviewOutcome 없음)는 다시 승인해도 바꾸지 않습니다. " +
                "불참한 회원에게 새 규정을 적용하려면 finalAttendanceStatus=ABSENT 로 반려한 뒤 새 reviewVersion 으로 승인합니다. " +
                "실제로 참여한 회원은 그 출석 상태로 반려하고 다시 승인하지 않습니다. " +
                "expectedAttendanceStatus 는 선택 값이지만 화면에 보여준 결과(approvalPreview)를 넣어 보내야 " +
                "다른 운영진의 같은 회원 다른 주차 심사로 결과가 바뀐 경우를 막습니다(ATTENDANCE-409-07). " +
                "이미 참여한 기록(PRESENT, LATE)이 있는 세션은 " +
                "코딩 테스트·취업 활동과 회사 출장·워크숍으로 승인할 수 없습니다(ATTENDANCE-409-09). " +
                "반려하거나, 출석 기록이 잘못됐으면 먼저 정정하세요. 출석 인정 유형은 승인할 수 있습니다. " +
                "지각 인정 승인을 반려로 정정해 한도가 비면 응답 reReviewCandidates 에 한도 초과 결석 사유서를 승인 순서로 돌려줍니다. " +
                "후보는 자동으로 바뀌지 않으며, 후보의 sessionId·memberId 경로에 후보 reviewVersion 으로 승인을 다시 요청할 때만 바뀝니다. " +
                "승인에서 반려로 정정할 때는 finalAttendanceStatus를 지정합니다. " +
                "활성 기수이고 지각 인정 마감이 19시 이내인 세션에 한해 PENDING을 선택해 디퍼의 인증을 다시 열 수 있습니다. " +
                "선택 가능 시간은 세션 당일 출석 인증 시작부터 19시 전까지입니다. " +
                "반려에서 승인으로 정정하면 사유 유형에 따른 결과로 바뀝니다. 지각 인정 유형은 이미 참여한 기록이 아닐 때만 승인할 수 있습니다.",
        requestBody =
            RequestBody(
                description =
                    "심사 결과가 실제로 바뀌면 커밋 후 제출자에게 결과별 푸시를 보냅니다: " +
                        "ABSENCE_REASON_APPROVED(인정결석), ABSENCE_REASON_LATE_APPROVED(지각 인정), " +
                        "ABSENCE_REASON_LIMIT_EXCEEDED(한도 초과 결석), ABSENCE_REASON_REJECTED(반려). 운영진 푸시는 없습니다. " +
                        "이전 reviewVersion으로 요청하면 ATTENDANCE-409-05를 반환합니다. " +
                        "정정 응답을 받지 못하고 같은 요청을 다시 보내도 이 오류가 날 수 있습니다. " +
                        "사유서와 출석을 다시 조회해 원하는 결과가 이미 반영됐는지 확인하세요. " +
                        "추가 정정이 필요하면 최신 상태를 확인한 뒤 새 reviewVersion으로 요청하세요.",
                required = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = AbsenceReasonReviewV3Request::class),
                        examples = [
                            ExampleObject(
                                name = "결석 사유 승인 요청 예시",
                                value = """
                                    {
                                        "approved": true,
                                        "expectedReviewVersion": "128:PENDING:2026-11-20T06:00:00Z",
                                        "expectedAttendanceStatus": "LATE"
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "유형을 알 수 없는 자유 입력 사유서 승인",
                                value = """
                                    {
                                        "approved": true,
                                        "expectedReviewVersion": "129:PENDING:2026-11-20T07:00:00Z",
                                        "reasonType": "FAMILY_WEDDING",
                                        "expectedAttendanceStatus": "EXCUSED_ABSENT"
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "한도 초과 결석 재심사",
                                value = """
                                    {
                                        "approved": true,
                                        "expectedReviewVersion": "130:APPROVED:2026-11-21T06:00:00Z",
                                        "expectedAttendanceStatus": "LATE"
                                    }
                                """,
                            ),
                            ExampleObject(
                                name = "승인에서 반려로 정정",
                                value = """
                                    {
                                        "approved": false,
                                        "expectedReviewVersion": "123:APPROVED:2026-11-07T06:00:00Z",
                                        "finalAttendanceStatus": "ABSENT"
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description =
                    "심사 결과. changed=false 면 이미 같은 결과라 아무것도 바꾸지 않았습니다. " +
                        "reReviewCandidates 가 비어 있으면 재심사 안내 없이 닫습니다.",
                useReturnTypeSchema = true,
            ),
            ApiResponse(
                responseCode = "404",
                description =
                    "SESSION-404-01 세션 없음, ATTENDANCE-404-01 승인할 출석 기록 없음, ATTENDANCE-404-02 사유서 없음, " +
                        "MEMBER-404-01 회원 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "400",
                description =
                    "ATTENDANCE-400-06 승인 취소 출석 상태 누락 또는 잘못된 상태 지정, " +
                        "승인으로 나올 수 없는 expectedAttendanceStatus(PENDING, PRESENT 등), " +
                        "GLOBAL-400-01 본문 형식 오류(approved·expectedReviewVersion 누락, 정해진 값이 아닌 enum), " +
                        "ATTENDANCE-400-10 유형을 알 수 없는 사유서를 reasonType 없이 승인, " +
                        "ATTENDANCE-400-11 선택지로 정해진 유형과 다른 reasonType",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "ATTENDANCE-409-05 확인한 뒤 바뀐 사유서(reviewVersion 불일치), ATTENDANCE-409-06 재인증 불가, " +
                        "ATTENDANCE-409-07 다른 주차 심사로 예상 출석 결과(expectedAttendanceStatus)가 바뀜, " +
                        "ATTENDANCE-409-09 이미 참여한 기록이 있는 세션을 지각 인정 유형으로 승인, " +
                        "ATTENDANCE-409-10 지금 쓰지 않는 출석 상태가 남은 기록(출석 정정 후 승인)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun reviewAbsenceReportV3(
        sessionId: SessionId,
        memberId: MemberId,
        request: AbsenceReasonReviewV3Request,
    ): CustomResponse<AbsenceReasonReviewResponse>

    @Operation(
        summary = "결석 사유 검토·정정 (운영진, 이전 버전)",
        deprecated = true,
        description =
            "요청 형식은 기존과 같고 응답 본문(data)이 없습니다. 승인 결과는 v3 와 같은 사유 유형 규칙으로 정하고, " +
                "이미 같은 결정이면 버전이 있어도 아무것도 바꾸지 않습니다(결과 재계산은 v3). " +
                "유형을 알 수 없는 자유 입력 사유서는 유형을 지정할 수 없어 승인할 수 없고(ATTENDANCE-400-10) 반려만 됩니다. " +
                "선택지 사유서를 승인하면 결과를 미리 보여주지 않은 채 유형과 한도에 따라 인정결석·지각·결석(한도 초과)이 됩니다. " +
                "어드민이 v3 로 옮기면 삭제합니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "심사 처리", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "404",
                description =
                    "SESSION-404-01 세션 없음, ATTENDANCE-404-01 승인할 출석 기록 없음, ATTENDANCE-404-02 사유서 없음, " +
                        "MEMBER-404-01 회원 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 본문 형식 오류, ATTENDANCE-400-06 승인 취소 출석 상태 누락 또는 잘못된 상태 지정, " +
                        "ATTENDANCE-400-10 유형을 알 수 없는 자유 입력 사유서 승인",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "ATTENDANCE-409-03 버전 없이 반려된 사유서 승인 또는 승인된 사유서 반려, " +
                        "ATTENDANCE-409-05 확인한 뒤 바뀐 사유서(reviewVersion 불일치), ATTENDANCE-409-06 재인증 불가, " +
                        "ATTENDANCE-409-09 이미 참여한 기록이 있는 세션을 지각 인정 유형으로 승인, " +
                        "ATTENDANCE-409-10 지금 쓰지 않는 출석 상태가 남은 기록(출석 정정 후 승인)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun reviewAbsenceReport(
        sessionId: SessionId,
        memberId: MemberId,
        request: AbsenceReasonReviewRequest,
    ): CustomResponse<Void>
}

private const val ABSENCE_REASON_IMAGE_FLOW =
    "POST /v3/images/uploads → 업로드 → POST /v3/images/uploads/{uploadId}/complete 200 으로 받은 imageId 들을 " +
        "imageIds 에 표시 순서로 담습니다(규칙은 imageIds 스키마). 내용과 첨부는 함께 저장되며 증빙이 한 장 이상 남아야 합니다. " +
        "검토 대기 사유서에 같은 내용·같은 첨부를 다시 보내면 아무것도 바꾸지 않고 200 을 돌려줍니다(알림·심사 버전 유지)."

private const val ABSENCE_REASON_400_DESCRIPTION =
    "ATTENDANCE-400-02 사유 없음, ATTENDANCE-400-03 50자 초과, " +
        "ATTENDANCE-400-04 없거나 본인 것이 아닌 이미지/잘못된 id, ATTENDANCE-400-05 같은 이미지 id 중복, " +
        "ATTENDANCE-400-07 증빙 없음(새 사유서 imageIds 생략, [] 요청, 첨부 없는 사유서의 생략), " +
        "ATTENDANCE-400-08 내용이 같은 이미지 중복, " +
        "ATTENDANCE-400-09 정해진 선택지가 아닌 사유(기존 자유 입력 사유서는 원문 그대로일 때만 유지)"

private const val ATTENDANCE_STATUS_VALUES =
    "PENDING, PRESENT, LATE, ABSENT, EXCUSED_ABSENT, EARLY_LEAVE, LATE_AND_EARLY_LEAVE"

private const val ATTENDANCE_STATUS_V2_DESCRIPTION =
    "attendanceStatus 는 $ATTENDANCE_STATUS_VALUES 중 하나이며 그 밖의 값은 400(GLOBAL-400-01)입니다. " +
        "EARLY_LEAVE 는 조퇴(결석 0.5회), LATE_AND_EARLY_LEAVE 는 한 세션의 지각+조퇴(결석 1회)이며 실제 결석(ABSENT)과 따로 저장합니다. " +
        "지각한 회원이 조퇴하면 LATE_AND_EARLY_LEAVE 로 합칩니다. 지각 기록에 EARLY_LEAVE, 조퇴 기록에 LATE 를 " +
        "그대로 보내면 기존 기록이 사라지므로 409(ATTENDANCE-409-08)로 거절합니다. 잘못 입력한 기록을 고칠 때만 correction=true 로 보냅니다. " +
        "조퇴가 포함된 상태로 바꾸면 출석 인증 시각(attendedAt)을 남기고, 그 밖의 상태는 기존처럼 지웁니다."

private const val LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION =
    "ATTENDANCE-409-08 정정(correction) 없이 지각 기록을 EARLY_LEAVE 로, 조퇴 기록을 LATE 로 덮어쓰려 함. " +
        "지각과 조퇴가 함께 있으면 LATE_AND_EARLY_LEAVE 로 보내고, 오입력 정정이면 correction=true 로 다시 보냅니다."

private const val V1_LATE_AND_EARLY_LEAVE_CONFLICT_DESCRIPTION =
    "ATTENDANCE-409-08 지각 기록을 EARLY_LEAVE 로, 조퇴 기록을 LATE 로 덮어쓰려 함. " +
        "v1은 정정(correction)을 받지 않으므로 LATE_AND_EARLY_LEAVE 로 합치거나, 오입력 정정은 v2에서 correction=true 로 보냅니다."

private const val APPROVED_REASON_CONFLICT_DESCRIPTION =
    "ATTENDANCE-409-04 승인된 사유서가 반영한 출석(인정결석·지각·한도 초과 결석)과 다른 상태로 바꾸려 함. " +
        "같은 상태로의 갱신과, 지각 인정으로 승인된 세션에 조퇴를 더한 LATE_AND_EARLY_LEAVE 는 허용합니다. " +
        "조퇴가 기록된 세션을 지각 인정으로 승인하면 출석은 LATE_AND_EARLY_LEAVE 가 됩니다. 운영진 화면은 응답 메시지를 그대로 보여주고 " +
        "해당 세션의 사유서 심사 화면으로 안내하세요. 정정은 사유서 심사(승인 취소 시 finalAttendanceStatus)에서 합니다."
