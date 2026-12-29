package core.persistence.expo

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import core.domain.notification.aggregate.NotificationExpoMessage
import io.netty.channel.ChannelOption
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.http.codec.json.Jackson2JsonDecoder
import org.springframework.http.codec.json.Jackson2JsonEncoder
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.ExchangeStrategies
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.netty.http.client.HttpClient
import reactor.netty.resources.ConnectionProvider
import reactor.util.retry.Retry
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.Duration

@Component
class ExpoPushClient(
    @Value("\${expo.push.url:https://exp.host/--/api/v2/push/send}")
    private val expoPushUrl: String,
    @Value("\${expo.push.access-token:#{null}}")
    private val expoAccessToken: String?,
    @Value("\${expo.push.receipts-url:https://exp.host/--/api/v2/push/getReceipts}")
    private val expoReceiptsUrl: String = "https://exp.host/--/api/v2/push/getReceipts",
) {
    private val logger = LoggerFactory.getLogger(ExpoPushClient::class.java)

    private val webClient: WebClient =
        WebClient
            .builder()
            .baseUrl(expoPushUrl)
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .exchangeStrategies(
                ExchangeStrategies
                    .builder()
                    .codecs { configurer ->
                        val objectMapper =
                            ObjectMapper()
                                .registerKotlinModule()
                                .setSerializationInclusion(JsonInclude.Include.NON_NULL)
                        configurer.defaultCodecs().jackson2JsonEncoder(Jackson2JsonEncoder(objectMapper))
                        configurer.defaultCodecs().jackson2JsonDecoder(Jackson2JsonDecoder(objectMapper))
                    }.build(),
            ).apply {
                if (!expoAccessToken.isNullOrBlank()) {
                    it.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer $expoAccessToken")
                }
            }.build()

    // An accepted POST may lose its response. Disable Netty's transparent connection retry as well.
    private val singleAttemptClient =
        webClient.mutate()
            .clientConnector(ReactorClientHttpConnector(HttpClient.create().disableRetry(true)))
            .build()

    /**
     * 결과를 분류해 돌려주는 호출 전용. 요청은 한 번만 보내고(Netty 의 재연결 재시도도 끔), 연결 단계에서 실패했는지
     * 응답을 기다리다 실패했는지 구분할 수 있게 연결 제한 시간을 응답 제한 시간보다 짧게 둔다.
     * 서버가 닫은 유휴 연결을 다시 써서 응답 없이 끊기는 일을 줄이려고 유휴 연결은 짧게만 보관한다.
     */
    private val outcomeClient =
        webClient.mutate()
            .clientConnector(
                ReactorClientHttpConnector(
                    HttpClient
                        .create(
                            ConnectionProvider.builder("expo-push-outcome")
                                .maxIdleTime(OUTCOME_MAX_IDLE_TIME)
                                .build(),
                        ).disableRetry(true)
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, OUTCOME_CONNECT_TIMEOUT_MS)
                        .responseTimeout(OUTCOME_RESPONSE_TIMEOUT),
                ),
            ).build()

    private val outcomeMapper = ObjectMapper()

    fun send(
        token: String,
        title: String,
        body: String,
        data: Map<String, Any>? = null,
        priority: ExpoPriority,
        sound: String = "default",
        badge: Int? = null,
    ): ExpoPushTicket? =
        try {
            val message: NotificationExpoMessage =
                NotificationExpoMessage(
                    to = token,
                    title = title,
                    body = body,
                    data = data,
                    priority = priority.value,
                    sound = sound,
                    badge = badge,
                )

            val response: ExpoPushResponse? = sendMessage(listOf(message))

            val ticket = response?.data?.firstOrNull()

            when (ticket?.status) {
                "ok" -> {
                    logger.info("푸시 알림 발송 성공 : id=${ticket.id}, token=$token")
                    ticket
                }

                else -> {
                    logger.error(
                        "푸시 알림 발송 실패 : message=${ticket?.message}, " +
                            "details=${ticket?.details}, token=$token",
                    )
                    ticket
                }
            }
        } catch (e: WebClientResponseException) {
            logger.error("Expo API 오류 : ${e.statusCode} - ${e.responseBodyAsString}", e)
            null
        } catch (e: Exception) {
            logger.error("알림 발송 실패 : ", e)
            null
        }

    fun sendBatch(
        tokens: List<String>,
        title: String,
        body: String,
        data: Map<String, Any>? = null,
        priority: ExpoPriority,
        retryTransport: Boolean = true,
    ): List<ExpoPushTicket?> {
        if (tokens.isEmpty()) {
            return emptyList()
        }

        return try {
            val messages: List<NotificationExpoMessage> =
                tokens.map { token ->
                    NotificationExpoMessage(
                        to = token,
                        title = title,
                        body = body,
                        data = data,
                        priority = priority.value,
                        sound = "default",
                    )
                }

            val response = sendMessage(messages, retryTransport)

            response?.data ?: emptyList()
        } catch (e: Exception) {
            logger.error("배치 알림 발송 실패 : ", e)
            List(tokens.size) { null }
        }
    }

    fun sendMessage(message: List<NotificationExpoMessage>): ExpoPushResponse? =
        sendMessage(
            message,
            retryTransport = true,
        )

    private fun sendMessage(
        message: List<NotificationExpoMessage>,
        retryTransport: Boolean,
    ): ExpoPushResponse? {
        val client = if (retryTransport) webClient else singleAttemptClient
        val request = client.post().bodyValue(message).retrieve().bodyToMono(ExpoPushResponse::class.java)
        val response =
            if (retryTransport) {
                request.retryWhen(Retry.backoff(3, Duration.ofMillis(100)).maxBackoff(Duration.ofSeconds(2)))
            } else {
                request
            }
        return response.doOnError(WebClientResponseException::class.java) { error ->
            logger.error("Expo API error: status={}", error.statusCode)
        }.block(Duration.ofSeconds(10))
    }

    /**
     * 메시지를 한 요청으로 한 번만 보내고 결과를 분류해 돌려준다. 예외를 던지지 않으며 스스로 재시도하지 않는다.
     *
     * - 연결하지 못했거나 Expo 가 429·5xx 로 답하면 [ExpoSendOutcome.NotAccepted]
     * - 그 밖의 4xx 는 [ExpoSendOutcome.Rejected]
     * - 요청을 보낸 뒤 응답이 끊겼거나 응답을 해석하지 못하면 [ExpoSendOutcome.Unknown]
     *
     * 응답 본문과 예외 메시지에는 토큰이 들어 있을 수 있어 로그에 남기지 않는다.
     */
    fun sendForOutcome(messages: List<NotificationExpoMessage>): ExpoSendOutcome {
        if (messages.isEmpty()) return ExpoSendOutcome.Tickets(emptyList())
        val body =
            try {
                outcomeClient.post().bodyValue(messages).retrieve().bodyToMono(String::class.java)
                    .block(OUTCOME_BLOCK_TIMEOUT)
            } catch (e: WebClientResponseException) {
                val status = e.statusCode.value()
                logger.warn("Expo push request failed: status={}", status)
                return if (status == TOO_MANY_REQUESTS || status >= SERVER_ERROR) {
                    ExpoSendOutcome.NotAccepted("HTTP_$status")
                } else {
                    ExpoSendOutcome.Rejected("HTTP_$status")
                }
            } catch (e: Exception) {
                val connectFailed = isConnectFailure(e)
                logger.warn("Expo push request failed: error={}, connectFailed={}", e.javaClass.name, connectFailed)
                return if (connectFailed) {
                    ExpoSendOutcome.NotAccepted(REASON_CONNECT_FAILED)
                } else {
                    ExpoSendOutcome.Unknown(REASON_RESPONSE_LOST)
                }
            }
        val tickets = parseTickets(body)
        return when {
            tickets == null -> ExpoSendOutcome.Unknown(REASON_MALFORMED_RESPONSE)
            tickets.size != messages.size -> ExpoSendOutcome.Unknown(REASON_TICKET_COUNT_MISMATCH)
            else -> ExpoSendOutcome.Tickets(tickets)
        }
    }

    /** 티켓 ID 로 영수증을 조회한다. 읽기 요청이라 실패하면 호출한 쪽이 나중에 다시 조회하면 된다. 예외를 던지지 않는다. */
    fun fetchReceipts(ticketIds: List<String>): ExpoReceiptOutcome {
        if (ticketIds.isEmpty()) return ExpoReceiptOutcome.Receipts(emptyMap())
        val body =
            try {
                outcomeClient.post().uri(expoReceiptsUrl).bodyValue(mapOf("ids" to ticketIds)).retrieve()
                    .bodyToMono(String::class.java)
                    .block(OUTCOME_BLOCK_TIMEOUT)
            } catch (e: WebClientResponseException) {
                logger.warn("Expo receipt request failed: status={}", e.statusCode.value())
                return ExpoReceiptOutcome.Failed("HTTP_${e.statusCode.value()}")
            } catch (e: Exception) {
                logger.warn("Expo receipt request failed: error={}", e.javaClass.name)
                return ExpoReceiptOutcome.Failed(REASON_REQUEST_FAILED)
            }
        val data = parse(body)?.get("data")
        if (data == null || !data.isObject) return ExpoReceiptOutcome.Failed(REASON_MALFORMED_RESPONSE)
        val receipts = LinkedHashMap<String, ExpoPushReceipt>()
        data.fields().forEach { (ticketId, receipt) ->
            val status = receipt.get("status")?.takeIf { it.isTextual }?.asText() ?: return@forEach
            receipts[ticketId] = ExpoPushReceipt(status = status, error = errorCodeOf(receipt))
        }
        return ExpoReceiptOutcome.Receipts(receipts)
    }

    private fun parseTickets(body: String?): List<ExpoPushTicket>? {
        val data = parse(body)?.get("data")
        if (data == null || !data.isArray) return null
        return data.map { ticket ->
            val status = ticket.get("status")?.takeIf { it.isTextual }?.asText() ?: return null
            // message 에는 토큰이 들어 있을 수 있어 옮기지 않는다. 분류에는 details.error 만 쓴다.
            ExpoPushTicket(
                status = status,
                id = ticket.get("id")?.takeIf { it.isTextual }?.asText(),
                details = errorCodeOf(ticket)?.let { mapOf("error" to it) },
            )
        }
    }

    private fun parse(body: String?): JsonNode? =
        try {
            body?.let(outcomeMapper::readTree)
        } catch (e: Exception) {
            null
        }

    private fun errorCodeOf(node: JsonNode): String? =
        node.get(
            "details",
        )?.get("error")?.takeIf { it.isTextual }?.asText()

    /** 연결을 맺기 전에 실패했으면 요청은 나가지 않았다. 그 밖의 실패는 요청이 나갔을 수 있다고 본다. */
    private fun isConnectFailure(error: Throwable): Boolean =
        generateSequence(error) { it.cause }
            .take(MAX_CAUSE_DEPTH)
            .any { it is ConnectException || it is UnknownHostException || it is NoRouteToHostException }

    companion object {
        private const val OUTCOME_CONNECT_TIMEOUT_MS = 3_000
        private val OUTCOME_RESPONSE_TIMEOUT: Duration = Duration.ofSeconds(8)
        private val OUTCOME_BLOCK_TIMEOUT: Duration = Duration.ofSeconds(10)
        private val OUTCOME_MAX_IDLE_TIME: Duration = Duration.ofSeconds(20)
        private const val TOO_MANY_REQUESTS = 429
        private const val SERVER_ERROR = 500
        private const val MAX_CAUSE_DEPTH = 10
        private const val REASON_CONNECT_FAILED = "CONNECT_FAILED"
        private const val REASON_RESPONSE_LOST = "RESPONSE_LOST"
        private const val REASON_REQUEST_FAILED = "REQUEST_FAILED"
        private const val REASON_MALFORMED_RESPONSE = "MALFORMED_RESPONSE"
        private const val REASON_TICKET_COUNT_MISMATCH = "TICKET_COUNT_MISMATCH"
    }
}
