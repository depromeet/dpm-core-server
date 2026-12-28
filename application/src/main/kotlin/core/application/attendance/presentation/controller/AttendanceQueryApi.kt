package core.application.attendance.presentation.controller

import core.application.attendance.presentation.response.DetailAttendancesBySessionResponse
import core.application.attendance.presentation.response.DetailMemberAttendancesResponse
import core.application.attendance.presentation.response.MemberAttendancesResponse
import core.application.attendance.presentation.response.MyAbsenceReasonResponse
import core.application.attendance.presentation.response.MyDetailAttendanceBySessionResponse
import core.application.attendance.presentation.response.SessionAbsenceReasonsResponse
import core.application.attendance.presentation.response.SessionRosterResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Attendance Query", description = "출석 조회 API")
interface AttendanceQueryApi {
    @Operation(
        summary = "세션 전체 출석 명단 조회 (운영진)",
        description =
            "현재 활성 기수 세션의 출석 명단을 필터와 페이지 없이 전부 조회합니다. " +
                "대상은 해당 기수 DEEPER만이며 signupEmail 이 @dpm.test 인 QA 계정은 제외합니다(로그인·마이페이지는 가능). " +
                "이름, 상태, 팀, 파트, 내 팀 필터는 프론트에서 하며 내 팀은 myTeamNumber(현재 기수 팀, 없으면 null)로 고릅니다. " +
                "totalElements 는 members 전체 인원(결석·미인증 포함)입니다. " +
                "상태별 인원은 이 명단으로 프론트에서 계산합니다. " +
                "팀 선택지(멤버가 없는 팀 포함)는 GET /v3/cohorts/current/teams, " +
                "파트 선택지는 GET /v3/members/parts 로 조회합니다. " +
                "members 는 팀 번호(팀 없음은 마지막), 이름, ID 순이고 teamNumber 는 팀이 없으면 null 입니다. " +
                "운영진이 상태를 바꾼 기록은 isManuallyUpdated 가 true 이고 attendedAt 은 null 입니다(조퇴·지각+조퇴는 인증 시각을 그대로 줍니다). " +
                "absenceReason 은 이 세션에 제출한 가장 최근 결석 사유서 내용(없으면 null)이며 첨부 이미지는 주지 않습니다. " +
                "없거나 삭제됐거나 현재 기수가 아닌 세션이면 404 입니다. " +
                DATE_TIME_DESCRIPTION,
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "세션 전체 출석 명단 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "세션 전체 출석 명단 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "GLOBAL-200-01",
                                        "data": {
                                            "members": [
                                                {
                                                    "id": 1,
                                                    "name": "김철수",
                                                    "teamNumber": 1,
                                                    "isAdmin": false,
                                                    "part": "SERVER",
                                                    "attendanceStatus": "PRESENT",
                                                    "attendedAt": "2025-08-02T13:55:12",
                                                    "isManuallyUpdated": false,
                                                    "absenceReason": null
                                                },
                                                {
                                                    "id": 2,
                                                    "name": "최지우",
                                                    "teamNumber": null,
                                                    "isAdmin": true,
                                                    "part": "WEB",
                                                    "attendanceStatus": "EXCUSED_ABSENT",
                                                    "attendedAt": null,
                                                    "isManuallyUpdated": true,
                                                    "absenceReason": "병원 진료"
                                                }
                                            ],
                                            "myTeamNumber": 1,
                                            "totalElements": 2
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getSessionRoster(
        sessionId: SessionId,
        memberId: MemberId,
    ): CustomResponse<SessionRosterResponse>

    @Operation(
        summary = "사람별 출석 조회 (운영진)",
        description =
            "현재 활성 기수 DEEPER(출석 기록이 없어도 포함, signupEmail @dpm.test 제외)의 수료 판정을 페이지 없이 조회합니다. " +
                "teams 로 현재 기수 최신 배정 팀 번호를 여러 개 고를 수 있으며(teams=1&teams=2 또는 teams=1,2), 없거나 비면 전원입니다. " +
                "이름, 상태, 파트, 내 팀 필터와 필터별 인원 수 계산은 프론트에서 합니다. " +
                "myTeamNumber 는 조회한 운영진의 현재 기수 팀 번호이며 없으면 null 입니다. " +
                "totalElements 는 teams 와 무관하게 현재 기수 DEEPER(삭제되지 않음, QA 제외) 수입니다" +
                "(출석 기록이 없거나 팀이 없는 멤버 포함). " +
                "members 는 팀 번호(팀 없음은 마지막), 이름, ID 순이고 팀이 없는 멤버의 teamNumber 는 0 입니다. " +
                "members[].attendanceStatus 는 조회 시점에 계산한 수료 판정(NORMAL/AT_RISK/IMPOSSIBLE)이며 " +
                "분모는 현재 기수의 삭제되지 않은 전체 세션 수입니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "사람별 출석 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "사람별 출석 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "GLOBAL-200-01",
                                        "data": {
                                            "members": [
                                                {
                                                    "id": 1,
                                                    "name": "김철수",
                                                    "teamNumber": 1,
                                                    "isAdmin": false,
                                                    "part": "SERVER",
                                                    "attendanceStatus": "AT_RISK"
                                                },
                                                {
                                                    "id": 2,
                                                    "name": "최지우",
                                                    "teamNumber": 0,
                                                    "isAdmin": true,
                                                    "part": "WEB",
                                                    "attendanceStatus": "NORMAL"
                                                }
                                            ],
                                            "myTeamNumber": 1,
                                            "totalElements": 2
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getMemberAttendances(
        memberId: MemberId,
        @Parameter(
            description = "현재 기수 최신 배정 팀 번호. 여러 개면 그중 하나에 속한 멤버. 없거나 비면 전체",
            example = "1,2",
        )
        teams: List<Int>?,
    ): CustomResponse<MemberAttendancesResponse>

    @Operation(
        summary = "세션별 개인 출석 상세 조회 (운영진)",
        description =
            "세션별 개인 출석을 조회합니다. member.attendanceStatus 는 사람별 출석 조회와 같은 집계로 계산한 그 세션 기수의 수료 판정입니다. " +
                "같은 세션에 살아 있는 기록이 여러 개면 attendance_id 가 가장 큰 기록을 씁니다. " +
                "attendance.updatedAt 은 운영진 변경 시각(없으면 null)이며, 운영진이 바꾼 기록의 attendedAt 은 null 입니다" +
                "(조퇴·지각+조퇴는 인증 시각을 그대로 줍니다). " +
                DATE_TIME_DESCRIPTION,
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "세션별 개인 출석 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "세션별 개인 출석 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "G000",
                                        "data": {
                                            "member": {
                                                "id": 1,
                                                "name": "김철수",
                                                "teamNumber": 2,
                                                "isAdmin": false,
                                                "part": "SERVER",
                                                "attendanceStatus": "NORMAL"
                                            },
                                            "session": {
                                                "id": 1,
                                                "week": 2,
                                                "eventName": "2주차 세션",
                                                "date": "2025-08-09T14:00:00.000000"
                                            },
                                            "attendance": {
                                                "status": "LATE",
                                                "attendedAt": null,
                                                "updatedAt": "2025-08-09T15:10:00.000000"
                                            }
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getAttendanceBySessionIdAndMemberId(
        sessionId: SessionId,
        memberId: MemberId,
    ): CustomResponse<DetailAttendancesBySessionResponse>

    @Operation(
        summary = "세션별 나의 출석 상세 조회",
        description =
            "지각 마감 후 attendance.canRegisterLateParticipation이 true이면 코드 입력 버튼을 열어주세요. " +
                "등록에 성공하거나 세션 당일 19:00(한국 시간)이 되면 false입니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "세션별 나의 출석 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(ref = "#/components/schemas/CustomResponseMyDetailAttendanceBySessionResponse"),
                        examples = [
                            ExampleObject(
                                name = "세션별 나의 출석 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "GLOBAL-200-01",
                                        "data": {
                                            "attendance": {
                                                "status": "PRESENT",
                                                "attendedAt": "2025-08-09T14:05:12.000000",
                                                "canRegisterLateParticipation": false
                                            },
                                            "session": {
                                                "week": 1,
                                                "eventName": "디프만 17기 OT",
                                                "date": "2025-08-09T14:00:00.000000",
                                                "place": "공덕"
                                            }
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getMyAttendanceBySessionId(
        sessionId: SessionId,
        memberId: MemberId,
    ): CustomResponse<MyDetailAttendanceBySessionResponse>

    @Operation(
        summary = "사람별 출석 상세 조회",
        description = "사람별 출석을 상세하게 조회합니다. " + MEMBER_ATTENDANCE_OVERVIEW_DESCRIPTION,
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "사람별 출석 상세 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "사람별 출석 상세 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "G000",
                                        "data": {
                                            "member": {
                                                "id": 1,
                                                "name": "김철수",
                                                "teamNumber": 2,
                                                "isAdmin": false,
                                                "part": "SERVER",
                                                "attendanceStatus": "NORMAL"
                                            },
                                            "attendance": {
                                                "presentCount": 1,
                                                "lateCount": 1,
                                                "excusedAbsentCount": 0,
                                                "absentCount": 1,
                                                "earlyLeaveCount": 0,
                                                "lateAndEarlyLeaveCount": 0
                                            },
                                            "sessions": [
                                                {
                                                    "id": 1,
                                                    "week": 1,
                                                    "eventName": "디프만 17기 OT",
                                                    "date": "2025-08-02T14:00:00.000000",
                                                    "attendanceStatus": "PRESENT",
                                                    "attendedAt": "2025-08-02T13:58:21.000000",
                                                    "isOnline": false,
                                                    "place": "공덕 창업허브",
                                                    "absenceReason": null
                                                },
                                                {
                                                    "id": 6,
                                                    "week": 2,
                                                    "eventName": "2주차 세션",
                                                    "date": "2025-08-09T14:00:00.000000",
                                                    "attendanceStatus": "LATE",
                                                    "attendedAt": "2025-08-09T14:09:12.000000",
                                                    "isOnline": true,
                                                    "place": "온라인",
                                                    "absenceReason": null
                                                },
                                                {
                                                    "id": 9,
                                                    "week": 3,
                                                    "eventName": "3주차 세션",
                                                    "date": "2025-08-16T14:00:00.000000",
                                                    "attendanceStatus": "ABSENT",
                                                    "attendedAt": null,
                                                    "isOnline": false,
                                                    "place": "공덕 창업허브",
                                                    "absenceReason": {
                                                        "id": 3,
                                                        "contents": "병원 진료",
                                                        "status": "PENDING",
                                                        "imageIds": [12, 15],
                                                        "images": [
                                                            { "imageId": 12, "fileName": "진단서.jpg" },
                                                            { "imageId": 15, "fileName": null }
                                                        ]
                                                    }
                                                }
                                            ]
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getDetailMemberAttendances(memberId: MemberId): CustomResponse<DetailMemberAttendancesResponse>

    @Operation(
        summary = "나의 출석 리스트 상세 조회",
        description =
            "나의 출석 리스트를 상세하게 조회합니다. 로그인만 있으면 되고 read:attendance 권한은 필요 없다 " +
                "(GUEST·승인 대기 유저도 마이페이지 진입용). " +
                "활성 기수 미소속이면 집계 0·sessions []·NORMAL 로 주고 404 하지 않는다. " +
                MEMBER_ATTENDANCE_OVERVIEW_DESCRIPTION,
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "나의 출석 리스트 상세 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "나의 출석 리스트 상세 조회 성공 응답",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "G000",
                                        "data": {
                                            "member": {
                                                "id": 1,
                                                "name": "김철수",
                                                "teamNumber": 2,
                                                "isAdmin": false,
                                                "part": "SERVER",
                                                "attendanceStatus": "NORMAL"
                                            },
                                            "attendance": {
                                                "presentCount": 1,
                                                "lateCount": 1,
                                                "excusedAbsentCount": 0,
                                                "absentCount": 1,
                                                "earlyLeaveCount": 0,
                                                "lateAndEarlyLeaveCount": 0
                                            },
                                            "sessions": [
                                                {
                                                    "id": 1,
                                                    "week": 1,
                                                    "eventName": "디프만 17기 OT",
                                                    "date": "2025-08-02T14:00:00.000000",
                                                    "attendanceStatus": "PRESENT",
                                                    "attendedAt": "2025-08-02T13:58:21.000000",
                                                    "isOnline": false,
                                                    "place": "공덕 창업허브",
                                                    "absenceReason": null
                                                },
                                                {
                                                    "id": 6,
                                                    "week": 2,
                                                    "eventName": "2주차 세션",
                                                    "date": "2025-08-09T14:00:00.000000",
                                                    "attendanceStatus": "LATE",
                                                    "attendedAt": "2025-08-09T14:09:12.000000",
                                                    "isOnline": true,
                                                    "place": "온라인",
                                                    "absenceReason": null
                                                },
                                                {
                                                    "id": 9,
                                                    "week": 3,
                                                    "eventName": "3주차 세션",
                                                    "date": "2025-08-16T14:00:00.000000",
                                                    "attendanceStatus": "ABSENT",
                                                    "attendedAt": null,
                                                    "isOnline": false,
                                                    "place": "공덕 창업허브",
                                                    "absenceReason": {
                                                        "id": 3,
                                                        "contents": "병원 진료",
                                                        "status": "PENDING",
                                                        "imageIds": [12, 15],
                                                        "images": [
                                                            { "imageId": 12, "fileName": "진단서.jpg" },
                                                            { "imageId": 15, "fileName": null }
                                                        ]
                                                    }
                                                }
                                            ]
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getMyDetailAttendances(memberId: MemberId): CustomResponse<DetailMemberAttendancesResponse>

    @Operation(
        summary = "내 결석 사유서 조회",
        description =
            "로그인한 디퍼가 해당 세션에 제출한 결석 사유서를 조회합니다. 제출 이력이 없으면 data 가 비어있습니다. " +
                "images 는 첨부 이미지 id 와 원본 파일명(표시 순서, 없으면 [])이며 조회 URL 은 GET /v3/images/{imageId} 로 받습니다. " +
                "파일명 없이 올렸거나 파일명 저장 전에 올린 이미지는 fileName 이 null 입니다. " +
                "imageIds 는 같은 순서의 id 목록으로 호환을 위해 유지합니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "내 결석 사유서 조회 성공",
                useReturnTypeSchema = true,
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "내 결석 사유서",
                                value = """
                                    {
                                        "status": "OK",
                                        "message": "요청에 성공했습니다",
                                        "code": "G000",
                                        "data": {
                                            "contents": "병원 진료",
                                            "status": "PENDING",
                                            "imageIds": [12, 15],
                                            "images": [
                                                { "imageId": 12, "fileName": "진단서.jpg" },
                                                { "imageId": 15, "fileName": null }
                                            ],
                                            "createdAt": "2025-08-16T15:00:00",
                                            "updatedAt": null
                                        }
                                    }
                                """,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun getMyAbsenceReason(
        sessionId: SessionId,
        memberId: MemberId,
    ): CustomResponse<MyAbsenceReasonResponse>

    @Operation(
        summary = "세션 결석 사유서 목록 조회 (운영진)",
        description =
            "운영진이 해당 세션에 제출된 모든 결석 사유서를 제출자 이름과 함께 조회합니다. " +
                "reasons[].images 는 첨부 이미지 id 와 원본 파일명(표시 순서, 없으면 [])이며 " +
                "조회 URL 은 GET /v3/images/{imageId}, 다운로드는 GET /v3/images/{imageId}/download 로 받습니다. " +
                "파일명 없이 올렸거나 파일명 저장 전에 올린 이미지는 fileName 이 null 입니다. " +
                "reasons[].imageIds 는 같은 순서의 id 목록으로 호환을 위해 유지합니다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "세션 결석 사유서 목록 조회 성공",
                useReturnTypeSchema = true,
            ),
        ],
    )
    fun getSessionAbsenceReasons(sessionId: SessionId): CustomResponse<SessionAbsenceReasonsResponse>
}

private const val DATE_TIME_DESCRIPTION =
    "날짜/시각은 Asia/Seoul 기준 오프셋 없는 ISO-8601 문자열(예: 2025-08-09T14:00:00)이며 표시 형식은 프론트에서 정한다."

private const val MEMBER_ATTENDANCE_OVERVIEW_DESCRIPTION =
    "현재 활성 기수 기준이다. 현재 기수 소속이면 출석 기록이 없어도 집계 0, sessions [], 판정 NORMAL 로 준다. " +
        "없거나 삭제됐거나 현재 기수 소속이 아닌 멤버면 404(ATTENDANCE-404-01)다. " +
        "member.attendanceStatus 는 조회 시점에 계산한 수료 판정(NORMAL/AT_RISK/IMPOSSIBLE)이며 사람별 출석 조회와 같은 집계를 쓴다. " +
        "결석·지각+조퇴 1회, 지각·조퇴 0.5회로 환산하고 인정 결석은 출석으로, 미인증(PENDING)은 0으로 본다. " +
        "온라인·오프라인 구분 없이 합산하며 출석률 조건은 적용하지 않는다. " +
        "IMPOSSIBLE: 환산 결석 4회 이상. AT_RISK: 환산 결석 3회 이상이며 IMPOSSIBLE을 우선 적용한다. " +
        "출석 인증이 시작되지 않은 세션의 기록(미리 승인한 사유서 결과 포함)은 출석 횟수와 판정에 넣지 않고 시작 시각부터 반영하며, " +
        "sessions 목록에는 그대로 보인다. " +
        "삭제된 세션과 기록은 빼고, 같은 세션에 살아 있는 기록이 여러 개면 attendance_id 가 가장 큰 기록을 쓴다. " +
        "sessions[].attendedAt 은 실제 출석 인증 시각이며 인증하지 않았거나 운영진이 상태를 바꿨으면 null 이다" +
        "(조퇴·지각+조퇴는 인증 시각을 그대로 준다). " +
        "sessions[].place 는 온라인 세션이면 \"온라인\", 오프라인이면 저장된 장소명이다. " +
        "sessions[].absenceReason 은 해당 세션에 제출한 결석 사유서이며 없으면 null 이다. " +
        "absenceReason.images 는 첨부 이미지 id 와 원본 파일명(표시 순서, 없으면 [])이며, " +
        "파일명 없이 올렸거나 파일명 저장 전에 올린 이미지는 fileName 이 null 이다. " +
        "absenceReason.imageIds 는 같은 순서의 id 목록으로 호환을 위해 유지한다. " +
        DATE_TIME_DESCRIPTION
