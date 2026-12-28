package core.application.attendance.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.attendance.application.service.AbsenceReasonCommandService
import core.application.attendance.application.service.AttendanceCommandService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Clock

@SpringJUnitConfig(AttendanceCommandOpenApiContractTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class AttendanceCommandOpenApiContractTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    private lateinit var mvc: MockMvc
    private lateinit var document: JsonNode

    @BeforeEach
    fun setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build()
        document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
    }

    @Test
    fun `v3 심사는 버전 필수 요청 스키마와 심사 결과 응답을 선언한다`() {
        val operation = operation("/v3/sessions/{sessionId}/absence-reasons/{memberId}/review", "patch")
        val request = requestSchema(operation)
        assertThat(fieldNames(request.path("properties")))
            .contains("approved", "expectedReviewVersion", "finalAttendanceStatus", "reasonType", "expectedAttendanceStatus")
        assertThat(request.path("required").map { it.asText() }).contains("approved", "expectedReviewVersion")
        operation.path("requestBody").path("content").path("application/json").path("examples").forEach { example ->
            assertThat(example.path("value").toString()).contains("expectedReviewVersion")
        }

        val ok = operation.path("responses").path("200").path("content").path("application/json").path("schema").path("\$ref").asText()
        assertThat(ok).isEqualTo("#/components/schemas/CustomResponseAbsenceReasonReviewResponse")
        val wrapper = document.path("components").path("schemas").path("CustomResponseAbsenceReasonReviewResponse")
        assertThat(wrapper.path("properties").path("data").path("\$ref").asText()).isEqualTo("#/components/schemas/AbsenceReasonReviewResponse")
    }

    @Test
    fun `v2 심사는 기존 요청 필드만 노출한다`() {
        val request = requestSchema(operation("/v2/sessions/{sessionId}/absence-reasons/{memberId}/review", "patch"))
        assertThat(fieldNames(request.path("properties")))
            .containsExactlyInAnyOrder("approved", "expectedReviewVersion", "finalAttendanceStatus")
    }

    private fun operation(
        path: String,
        method: String,
    ): JsonNode {
        val operation = document.path("paths").path(path).path(method)
        assertThat(operation.isMissingNode).describedAs("$method $path").isFalse()
        return operation
    }

    private fun requestSchema(operation: JsonNode): JsonNode {
        val schema = operation.path("requestBody").path("content").path("application/json").path("schema")
        val ref = schema.path("\$ref").asText()
        return if (ref.isEmpty()) schema else document.path("components").path("schemas").path(ref.substringAfterLast('/'))
    }

    private fun fieldNames(node: JsonNode): List<String> = node.fieldNames().asSequence().toList()

    @Configuration
    @EnableWebMvc
    @Import(
        AttendanceCommandController::class,
        GlobalExceptionHandler::class,
        SwaggerConfig::class,
        SwaggerConvertersConfig::class,
        OperationIdCustomizer::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config : WebMvcConfigurer {
        @Bean
        fun attendanceCommandService(): AttendanceCommandService = mock(AttendanceCommandService::class.java)

        @Bean
        fun absenceReasonCommandService(): AbsenceReasonCommandService = mock(AbsenceReasonCommandService::class.java)

        @Bean
        fun clock(): Clock = Clock.systemUTC()

        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver())
        }
    }
}
