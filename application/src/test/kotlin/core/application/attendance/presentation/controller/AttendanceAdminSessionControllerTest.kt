package core.application.attendance.presentation.controller

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.SerializationFeature
import core.application.attendance.application.exception.AttendanceNotFoundException
import core.application.attendance.application.service.AbsenceReasonCommandService
import core.application.attendance.application.service.AbsenceReasonQueryService
import core.application.attendance.application.service.AttendanceCommandService
import core.application.attendance.application.service.AttendanceQueryService
import core.application.attendance.presentation.response.DetailMemberAttendancesResponse
import core.application.attendance.presentation.response.DetailMemberInfo
import core.application.attendance.presentation.response.MemberAttendanceResponse
import core.application.attendance.presentation.response.MemberAttendancesResponse
import core.application.attendance.presentation.response.MemberDetailAttendanceCountInfo
import core.application.attendance.presentation.response.MemberDetailSessionInfo
import core.application.attendance.presentation.response.SessionRosterMemberResponse
import core.application.attendance.presentation.response.SessionRosterResponse
import core.application.cohort.application.service.CohortCommandService
import core.application.cohort.application.service.CohortQueryService
import core.application.cohort.presentation.controller.CohortController
import core.application.common.exception.GlobalExceptionHandler
import core.application.member.presentation.controller.MemberPartController
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.session.application.service.SessionQueryService
import core.application.session.presentation.controller.SessionQueryController
import core.application.sessionFeedback.application.service.SessionFeedbackFormQueryService
import core.application.sessionFeedback.application.service.SessionFeedbackListQueryService
import core.application.support.FakeCohortPersistencePort
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.inbound.command.AttendanceStatusUpdateCommand
import core.domain.attendance.port.inbound.query.GetDetailMemberAttendancesQuery
import core.domain.attendance.port.inbound.query.GetMemberAttendancesQuery
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.query.CohortTeamQueryModel
import core.domain.member.vo.MemberId
import core.domain.session.enums.SessionAttendanceStatus
import core.domain.session.port.inbound.query.SessionSelectorQueryModel
import core.domain.session.port.inbound.query.SessionWeekQueryModel
import core.domain.session.vo.SessionId
import core.domain.team.vo.TeamNumber
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.aop.framework.ProxyFactory
import org.springframework.http.MediaType
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

/** 운영진 세션 화면 API 의 경로 매칭, 요청 상태 검증, 메서드 권한을 확인한다. 보안 필터 체인은 띄우지 않는다. */
class AttendanceAdminSessionControllerTest {
    private val queryService: AttendanceQueryService = mock(AttendanceQueryService::class.java)
    private val commandService: AttendanceCommandService = mock(AttendanceCommandService::class.java)
    private val sessionQueryService: SessionQueryService = mock(SessionQueryService::class.java)
    private val cohorts = FakeCohortPersistencePort()

    private val mockMvc: MockMvc =
        MockMvcBuilders
            .standaloneSetup(
                withPreAuthorize(AttendanceQueryController(queryService, mock(AbsenceReasonQueryService::class.java))),
                withPreAuthorize(
                    AttendanceCommandController(commandService, mock(AbsenceReasonCommandService::class.java), Clock.systemUTC()),
                ),
                withPreAuthorize(
                    SessionQueryController(
                        sessionQueryService,
                        mock(SessionFeedbackFormQueryService::class.java),
                        mock(SessionFeedbackListQueryService::class.java),
                        Clock.systemUTC(),
                    ),
                ),
                withPreAuthorize(CohortController(CohortQueryService(cohorts), mock(CohortCommandService::class.java))),
                withPreAuthorize(MemberPartController()),
            ).setControllerAdvice(GlobalExceptionHandler())
            // Spring Boot 기본값처럼 날짜를 ISO 문자열로 쓰고, application.yml 처럼 enum 숫자를 거절한다.
            .setMessageConverters(
                MappingJackson2HttpMessageConverter(
                    Jackson2ObjectMapperBuilder
                        .json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                        .featuresToEnable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                        .build(),
                ),
            )
            .setCustomArgumentResolvers(CurrentMemberIdArgumentResolver())
            .build()

    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    @Test
    fun `운영진 전체 명단은 출석 수정 권한이 있어야 한다`() {
        loginAs(1L, "read:member", "read:attendance", "create:attendance")
        mockMvc
            .perform(get("/v3/sessions/3/attendances"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        verifyNoInteractions(queryService)

        loginAs(1L, "update:attendance")
        mockMvc.perform(get("/v3/sessions/3/attendances")).andExpect(status().isOk)
        verify(queryService).getSessionRoster(SessionId(3), MemberId(1))
    }

    @Test
    fun `수정 상태는 상태 이름만 받고 모르는 값이나 숫자는 v1·v2 단건과 일괄 모두 400 이다`() {
        loginAs(1L, "update:attendance")

        // 순서(ordinal) 숫자나 숫자 문자열도 상태 이름이 아니므로 거절한다.
        listOf("\"UNKNOWN\"", "\"early_leave\"", "\"present\"", "\"\"", "1", "\"1\"").forEach { invalid ->
            listOf("v1", "v2").forEach { version ->
                mockMvc
                    .perform(patchJson("/$version/sessions/3/attendances/7", """{"attendanceStatus":$invalid}"""))
                    .andExpect(status().isBadRequest)
                    .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
                mockMvc
                    .perform(patchJson("/$version/sessions/3/attendances/bulk", """{"attendanceStatus":$invalid,"memberIds":[1]}"""))
                    .andExpect(status().isBadRequest)
                    .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
            }
        }
        verifyNoInteractions(commandService)

        mockMvc
            .perform(patchJson("/v1/sessions/3/attendances/7", """{"attendanceStatus":"LATE"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
        verify(commandService).updateAttendanceStatus(AttendanceStatusUpdateCommand(SessionId(3), MemberId(7), AttendanceStatus.LATE))
    }

    @Test
    fun `v2 상태 수정은 조퇴 상태와 정정 여부를 받고 v1 은 정정 없이 처리한다`() {
        loginAs(1L, "update:attendance")

        mockMvc
            .perform(patchJson("/v2/sessions/3/attendances/7", """{"attendanceStatus":"LATE_AND_EARLY_LEAVE"}"""))
            .andExpect(status().isOk)
        verify(commandService).updateAttendanceStatus(
            AttendanceStatusUpdateCommand(SessionId(3), MemberId(7), AttendanceStatus.LATE_AND_EARLY_LEAVE, correction = false),
        )
        mockMvc
            .perform(patchJson("/v2/sessions/3/attendances/7", """{"attendanceStatus":"EARLY_LEAVE","correction":true}"""))
            .andExpect(status().isOk)
        verify(commandService).updateAttendanceStatus(
            AttendanceStatusUpdateCommand(SessionId(3), MemberId(7), AttendanceStatus.EARLY_LEAVE, correction = true),
        )
        mockMvc
            .perform(patchJson("/v2/sessions/3/attendances/bulk", """{"attendanceStatus":"EARLY_LEAVE","memberIds":[2,1],"correction":true}"""))
            .andExpect(status().isOk)
        verify(commandService).updateAttendanceStatusBulk(
            SessionId(3),
            AttendanceStatus.EARLY_LEAVE,
            listOf(MemberId(2), MemberId(1)),
            true,
        )
        // v1 에 correction 을 보내도 정정으로 처리하지 않는다.
        mockMvc
            .perform(patchJson("/v1/sessions/3/attendances/7", """{"attendanceStatus":"EARLY_LEAVE","correction":true}"""))
            .andExpect(status().isOk)
        verify(commandService).updateAttendanceStatus(
            AttendanceStatusUpdateCommand(SessionId(3), MemberId(7), AttendanceStatus.EARLY_LEAVE, correction = false),
        )
    }

    @Test
    fun `일괄 수정은 빈 대상이면 v1·v2 모두 400 이고 correction 이 null 이면 정정으로 처리하지 않는다`() {
        loginAs(1L, "update:attendance")
        listOf("v1", "v2").forEach { version ->
            mockMvc
                .perform(patchJson("/$version/sessions/3/attendances/bulk", """{"attendanceStatus":"EARLY_LEAVE","memberIds":[]}"""))
                .andExpect(status().isBadRequest)
        }
        verifyNoInteractions(commandService)

        val result =
            mockMvc
                .perform(patchJson("/v2/sessions/3/attendances/7", """{"attendanceStatus":"EARLY_LEAVE","correction":null}"""))
                .andReturn()
        if (result.response.status == 200) {
            verify(commandService).updateAttendanceStatus(
                AttendanceStatusUpdateCommand(SessionId(3), MemberId(7), AttendanceStatus.EARLY_LEAVE, correction = false),
            )
        } else {
            org.assertj.core.api.Assertions.assertThat(result.response.status).isEqualTo(400)
            verifyNoInteractions(commandService)
        }
    }

    @Test
    fun `명단 응답은 null 필드도 키로 주고 날짜는 ISO 문자열이다`() {
        loginAs(1L, "update:attendance")
        given(queryService.getSessionRoster(SessionId(3), MemberId(1))).willReturn(
            SessionRosterResponse(
                members =
                    listOf(
                        SessionRosterMemberResponse(1, "김철수", 1, false, "SERVER", "PRESENT", LocalDateTime.parse("2025-08-02T13:55:12"), false, null),
                        SessionRosterMemberResponse(2, "최지우", null, true, "WEB", "EXCUSED_ABSENT", null, true, "병원 진료"),
                    ),
                myTeamNumber = null,
            ),
        )

        mockMvc
            .perform(get("/v3/sessions/3/attendances"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data.members[0].attendedAt").value("2025-08-02T13:55:12"))
            .andExpect(jsonPath("$.data.members[1].isManuallyUpdated").value(true))
            // jsonPath exists 는 null 을 없음으로 보므로 키 존재로 확인한다
            .andExpect(jsonPath("$.data", hasKey("myTeamNumber")))
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.members[1]", hasKey("teamNumber")))
            .andExpect(jsonPath("$.data.members[1]", hasKey("attendedAt")))
    }

    @Test
    fun `사람별 목록은 출석 수정 권한이 있어야 하고 팀 필터만 받으며 예전 필터와 페이지 파라미터는 무시한다`() {
        loginAs(1L, "read:attendance")
        mockMvc
            .perform(get("/v3/members/attendances"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        verifyNoInteractions(queryService)

        // 디퍼도 가진 출석 생성 권한만으로는 다른 회원의 출석 현황을 볼 수 없다.
        loginAs(1L, "read:attendance", "create:attendance")
        mockMvc
            .perform(get("/v3/members/attendances"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        verifyNoInteractions(queryService)

        loginAs(1L, "update:attendance")
        mockMvc.perform(get("/v3/members/attendances").param("teams", "1", "2")).andExpect(status().isOk)
        mockMvc.perform(get("/v3/members/attendances").param("teams", "1,2")).andExpect(status().isOk)
        verify(queryService, times(2)).getMemberAttendances(GetMemberAttendancesQuery(MemberId(1), listOf(1, 2)))

        mockMvc
            .perform(
                get("/v3/members/attendances")
                    .param("name", "김철수")
                    .param("statuses", "ABSENT")
                    .param("onlyMyTeam", "true")
                    .param("page", "2")
                    .param("size", "5"),
            ).andExpect(status().isOk)
        verify(queryService).getMemberAttendances(GetMemberAttendancesQuery(MemberId(1), null))
    }

    @Test
    fun `세션별 개인 출석 상세는 출석 수정 권한이 있어야 해서 디퍼 권한으로는 다른 회원을 볼 수 없다`() {
        loginAs(1L, "read:attendance", "create:attendance")
        mockMvc
            .perform(get("/v3/sessions/3/attendances/2"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        verifyNoInteractions(queryService)
    }

    @Test
    fun `사람별 목록 응답은 members, null 인 myTeamNumber, totalElements 만 주고 팀 없음은 0 이다`() {
        loginAs(1L, "update:attendance")
        given(queryService.getMemberAttendances(GetMemberAttendancesQuery(MemberId(1), null))).willReturn(
            MemberAttendancesResponse(
                members =
                    listOf(
                        MemberAttendanceResponse(1, "김철수", TeamNumber(1), false, "SERVER", "AT_RISK"),
                        MemberAttendanceResponse(2, "최지우", TeamNumber(0), true, null, "NORMAL"),
                    ),
                myTeamNumber = null,
                totalElements = 5,
            ),
        )

        mockMvc
            .perform(get("/v3/members/attendances"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data", hasKey("myTeamNumber")))
            .andExpect(jsonPath("$.data.totalElements").value(5))
            .andExpect(jsonPath("$.data", not(hasKey("filter"))))
            .andExpect(jsonPath("$.data", not(hasKey("hasNext"))))
            .andExpect(jsonPath("$.data.members[*].id", contains(1, 2)))
            .andExpect(jsonPath("$.data.members[0].teamNumber").value(1))
            .andExpect(jsonPath("$.data.members[1].teamNumber").value(0))
            .andExpect(jsonPath("$.data.members[1].attendanceStatus").value("NORMAL"))
    }

    @Test
    fun `사람별 상세는 me 가 로그인만으로 본인 조회, id 는 update member 로 지정 멤버를 조회하고 없으면 404 다`() {
        loginAs(1L)
        mockMvc
            .perform(get("/v3/members/7/attendances"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        mockMvc.perform(get("/v3/members/me/attendances")).andExpect(status().isOk)
        verify(queryService).getMyDetailAttendances(MemberId(1))

        loginAs(1L, "update:member")
        mockMvc.perform(get("/v3/members/me/attendances")).andExpect(status().isOk)
        given(queryService.getDetailMemberAttendances(GetDetailMemberAttendancesQuery(MemberId(404))))
            .willThrow(AttendanceNotFoundException())
        mockMvc.perform(get("/v3/members/7/attendances")).andExpect(status().isOk)
        verify(queryService).getDetailMemberAttendances(GetDetailMemberAttendancesQuery(MemberId(7)))
        mockMvc
            .perform(get("/v3/members/404/attendances"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("ATTENDANCE-404-01"))
    }

    @Test
    fun `사람별 상세 응답은 집계 0 과 null 인 인증 시각도 키로 주고 날짜는 오프셋 없는 ISO 문자열이다`() {
        loginAs(1L)
        given(queryService.getMyDetailAttendances(MemberId(1))).willReturn(
            DetailMemberAttendancesResponse(
                member = DetailMemberInfo(1, "김철수", TeamNumber(0), false, null, "NORMAL"),
                attendance = MemberDetailAttendanceCountInfo(0, 0, 0, 0),
                sessions =
                    listOf(
                        MemberDetailSessionInfo(
                            id = 5,
                            week = 1,
                            eventName = "OT",
                            date = LocalDateTime.parse("2025-08-02T14:00:00"),
                            attendanceStatus = "EXCUSED_ABSENT",
                            attendedAt = null,
                            isOnline = false,
                            place = "공덕",
                            absenceReason = null,
                        ),
                    ),
            ),
        )

        mockMvc
            .perform(get("/v3/members/me/attendances"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.member.teamNumber").value(0))
            .andExpect(jsonPath("$.data.member.attendanceStatus").value("NORMAL"))
            .andExpect(jsonPath("$.data.attendance.absentCount").value(0))
            .andExpect(jsonPath("$.data.sessions[0].date").value("2025-08-02T14:00:00"))
            .andExpect(jsonPath("$.data.sessions[0]", hasKey("attendedAt")))
            .andExpect(jsonPath("$.data.sessions[0].attendedAt").value(nullValue()))
    }

    @Test
    fun `세션 선택은 v1 이 기존 세 필드 그대로이고 v3 가 확장 필드와 출석 인증 상태를 준다`() {
        loginAs(1L)
        val date = Instant.parse("2025-08-02T04:00:00Z")
        given(sessionQueryService.getSessionWeeks()).willReturn(listOf(SessionWeekQueryModel(SessionId(5), 1, date)))
        given(sessionQueryService.getSessionSelector(MemberId(1L))).willReturn(
            listOf(SessionSelectorQueryModel(SessionId(5), 1, date, "OT", "디프만 오프라인 장소", false, SessionAttendanceStatus.IN_PROGRESS)),
        )
        given(sessionQueryService.canRecordAttendance(MemberId(1L))).willReturn(true)

        mockMvc
            .perform(get("/v1/sessions/weeks"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.sessions[0].date").value("2025-08-02T13:00:00"))
            .andExpect(jsonPath("$.data.sessions[0].*", hasSize<Any>(3)))
        mockMvc
            .perform(get("/v3/sessions/weeks"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data.sessions[0].id").value(5))
            .andExpect(jsonPath("$.data.sessions[0].isOnline").value(false))
            .andExpect(jsonPath("$.data.sessions[0].attendanceStatus").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.data.sessions[0].canRecordAttendance").value(true))
            .andExpect(jsonPath("$.data.sessions[0].*", hasSize<Any>(8)))
    }

    @Test
    fun `회원 조회 또는 출석 수정 권한으로 활성 기수의 팀을 조회한다`() {
        val active = cohorts.save(Cohort(value = "17"))
        cohorts.activate(active.id!!)
        val higherInactive = cohorts.save(Cohort(value = "18"))
        cohorts.teams[active.id!!.value] = listOf(CohortTeamQueryModel(31, 1), CohortTeamQueryModel(37, 7))
        cohorts.teams[higherInactive.id!!.value] = listOf(CohortTeamQueryModel(41, 1))

        loginAs(1L, "read:attendance", "create:attendance")
        mockMvc
            .perform(get("/v3/cohorts/current/teams"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))

        listOf("read:member", "update:attendance").forEach { authority ->
            loginAs(1L, authority)
            mockMvc
                .perform(get("/v3/cohorts/current/teams"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
                .andExpect(jsonPath("$.data.teams[*].id", contains(31, 37)))
                .andExpect(jsonPath("$.data.teams[*].number", contains(1, 7)))
                .andExpect(jsonPath("$.data.teams[*].displayName", contains("1팀", "7팀")))
        }
    }

    @Test
    fun `회원 조회 또는 출석 수정 권한으로 파트 정의 순서 뒤에 미배정을 붙여 조회한다`() {
        loginAs(1L, "read:attendance", "create:attendance")
        mockMvc
            .perform(get("/v3/members/parts"))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))

        listOf("read:member", "update:attendance").forEach { authority ->
            loginAs(1L, authority)
            mockMvc
                .perform(get("/v3/members/parts"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
                .andExpect(jsonPath("$.data.parts", contains("WEB", "SERVER", "DESIGN", "IOS", "ANDROID", "UNASSIGNED")))
        }
    }

    /** 운영과 같은 @PreAuthorize 검사만 붙인다. */
    private fun withPreAuthorize(controller: Any): Any =
        ProxyFactory(controller)
            .apply {
                isProxyTargetClass = true
                addAdvisor(AuthorizationManagerBeforeMethodInterceptor.preAuthorize())
            }.proxy

    private fun patchJson(
        path: String,
        body: String,
    ) = patch(path).contentType(MediaType.APPLICATION_JSON).content(body)

    private fun loginAs(
        memberId: Long,
        vararg authorities: String,
    ) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(memberId.toString(), null, authorities.map(::SimpleGrantedAuthority))
    }
}
