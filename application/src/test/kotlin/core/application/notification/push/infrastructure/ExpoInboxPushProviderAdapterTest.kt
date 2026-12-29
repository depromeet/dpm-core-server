package core.application.notification.push.infrastructure

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import core.domain.notification.push.vo.InboxPushMessage
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import core.persistence.expo.ExpoInboxPushProviderAdapter
import core.persistence.expo.ExpoPushClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 실제 Expo 대신 로컬 HTTP 서버를 세워, 응답 종류에 따라 다시 보내도 되는 실패와 접수 여부를 모르는 실패를
 * 구분해 돌려주는지 검증한다. 어떤 경우에도 요청은 한 번만 나간다.
 */
class ExpoInboxPushProviderAdapterTest {
    private val mapper = jacksonObjectMapper()
    private val sendBodies = CopyOnWriteArrayList<String>()
    private val receiptBodies = CopyOnWriteArrayList<String>()
    private lateinit var server: HttpServer
    private lateinit var adapter: ExpoInboxPushProviderAdapter

    @Volatile private var sendHandler: (HttpExchange) -> Unit = { it.respond(200, """{"data":[]}""") }

    @Volatile private var receiptHandler: (HttpExchange) -> Unit = { it.respond(200, """{"data":{}}""") }

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/send") { exchange ->
            sendBodies += exchange.requestBody.use { String(it.readAllBytes()) }
            sendHandler(exchange)
        }
        server.createContext("/receipts") { exchange ->
            receiptBodies += exchange.requestBody.use { String(it.readAllBytes()) }
            receiptHandler(exchange)
        }
        server.start()
        adapter = adapterFor(server.address.port)
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `티켓을 보낸 순서대로 기기별 결과로 옮긴다`() {
        sendHandler = {
            it.respond(
                200,
                """
                {"data":[
                  {"status":"ok","id":"ticket-1"},
                  {"status":"error","message":"\"token-b\" is not a registered push notification recipient","details":{"error":"DeviceNotRegistered"}},
                  {"status":"error","message":"rate","details":{"error":"MessageRateExceeded"}},
                  {"status":"error","message":"too big","details":{"error":"MessageTooBig"}},
                  {"status":"error","message":"token-e 가 들어 있는 설명"},
                  {"status":"ok"}
                ]}
                """.trimIndent(),
            )
        }

        val result = adapter.send(listOf("token-a", "token-b", "token-c", "token-d", "token-e", "token-f").map(::message))

        assertThat(result).isEqualTo(
            InboxPushSendResult.Responded(
                listOf(
                    InboxPushTicket.Accepted("ticket-1"),
                    InboxPushTicket.DeviceNotRegistered,
                    InboxPushTicket.Throttled("MessageRateExceeded"),
                    InboxPushTicket.Rejected("MessageTooBig"),
                    InboxPushTicket.Rejected("UNSPECIFIED"),
                    InboxPushTicket.Accepted(null),
                ),
            ),
        )
        // 토큰이 섞일 수 있는 설명 문구는 결과로 옮기지 않는다.
        assertThat(result.toString()).doesNotContain("token-")
    }

    @Test
    fun `메시지에 제목, 본문, 부가 값과 유효 시간을 담아 한 요청으로 보낸다`() {
        sendHandler = { it.respond(200, """{"data":[{"status":"ok","id":"t1"},{"status":"ok","id":"t2"}]}""") }
        val expiresAt = Instant.parse("2026-12-29T04:00:00Z")

        adapter.send(listOf(message("token-a", expiresAt), message("token-b", expiresAt)))

        val sent: List<Map<String, Any?>> = mapper.readValue(sendBodies.single())
        assertThat(sent.map { it["to"] }).containsExactly("token-a", "token-b")
        assertThat(sent.first()).containsEntry("title", "제목").containsEntry("body", "본문")
        assertThat(sent.first()).containsEntry("expiration", expiresAt.epochSecond.toInt())
        assertThat(sent.first()["data"]).isEqualTo(mapOf("type" to "COFFEE_CHAT_REQUEST_RECEIVED", "targetId" to 31))
    }

    @Test
    fun `429 와 5xx 응답은 다시 보낼 수 있는 실패로 돌려주고 스스로 재시도하지 않는다`() {
        listOf(429, 500, 503).forEach { status ->
            sendBodies.clear()
            sendHandler = { it.respond(status, """{"errors":[{"code":"TOO_MANY_REQUESTS","message":"token-a"}]}""") }

            val result = adapter.send(listOf(message("token-a")))

            assertThat(result).isEqualTo(InboxPushSendResult.Retryable("HTTP_$status"))
            assertThat(sendBodies).hasSize(1)
        }
    }

    @Test
    fun `그 밖의 4xx 응답은 다시 보내도 소용없는 거부로 돌려준다`() {
        sendHandler = { it.respond(400, """{"errors":[{"code":"PUSH_TOO_MANY_NOTIFICATIONS","message":"too many"}]}""") }

        val result = adapter.send(listOf(message("token-a")))

        assertThat(result).isEqualTo(InboxPushSendResult.Rejected("HTTP_400"))
        assertThat(sendBodies).hasSize(1)
    }

    @Test
    fun `연결하지 못하면 요청이 나가지 않았으므로 다시 보낼 수 있는 실패로 돌려준다`() {
        val closedPort = ServerSocket(0).use { it.localPort }

        val result = adapterFor(closedPort).send(listOf(message("token-a")))

        assertThat(result).isEqualTo(InboxPushSendResult.Retryable("CONNECT_FAILED"))
    }

    @Test
    fun `요청을 받은 서버가 응답 없이 연결을 끊으면 접수 불명으로 돌려주고 다시 보내지 않는다`() {
        sendHandler = { it.close() }

        val result = adapter.send(listOf(message("token-a")))

        assertThat(result).isEqualTo(InboxPushSendResult.Uncertain("RESPONSE_LOST"))
        assertThat(sendBodies).hasSize(1)
    }

    @Test
    fun `응답을 해석할 수 없거나 티켓 수가 맞지 않으면 접수 불명으로 돌려준다`() {
        sendHandler = { it.respond(200, "<html>bad gateway</html>") }
        assertThat(adapter.send(listOf(message("token-a")))).isEqualTo(InboxPushSendResult.Uncertain("MALFORMED_RESPONSE"))

        sendHandler = { it.respond(200, """{"errors":[{"code":"UNKNOWN"}]}""") }
        assertThat(adapter.send(listOf(message("token-a")))).isEqualTo(InboxPushSendResult.Uncertain("MALFORMED_RESPONSE"))

        sendHandler = { it.respond(200, """{"data":[{"status":"ok","id":"t1"}]}""") }
        assertThat(adapter.send(listOf(message("token-a"), message("token-b"))))
            .isEqualTo(InboxPushSendResult.Uncertain("TICKET_COUNT_MISMATCH"))
    }

    @Test
    fun `보낼 메시지가 없으면 요청하지 않는다`() {
        assertThat(adapter.send(emptyList())).isEqualTo(InboxPushSendResult.Responded(emptyList()))
        assertThat(adapter.fetchReceipts(emptyList())).isEqualTo(InboxPushReceiptResult.Responded(emptyMap()))

        assertThat(sendBodies).isEmpty()
        assertThat(receiptBodies).isEmpty()
    }

    @Test
    fun `영수증을 티켓 ID 로 조회해 결과별로 옮기고 아직 없는 영수증은 결과에서 뺀다`() {
        receiptHandler = {
            it.respond(
                200,
                """
                {"data":{
                  "t-ok":{"status":"ok"},
                  "t-gone":{"status":"error","message":"gone","details":{"error":"DeviceNotRegistered"}},
                  "t-cred":{"status":"error","message":"cred","details":{"error":"InvalidCredentials"}},
                  "t-odd":{"status":"error","message":"설명만 있는 오류"}
                }}
                """.trimIndent(),
            )
        }

        val result = adapter.fetchReceipts(listOf("t-ok", "t-gone", "t-cred", "t-odd", "t-pending"))

        assertThat(mapper.readValue<Map<String, List<String>>>(receiptBodies.single()))
            .isEqualTo(mapOf("ids" to listOf("t-ok", "t-gone", "t-cred", "t-odd", "t-pending")))
        assertThat(result).isEqualTo(
            InboxPushReceiptResult.Responded(
                mapOf(
                    "t-ok" to InboxPushReceipt.Accepted,
                    "t-gone" to InboxPushReceipt.DeviceNotRegistered,
                    "t-cred" to InboxPushReceipt.Failed("InvalidCredentials"),
                    "t-odd" to InboxPushReceipt.Failed("UNSPECIFIED"),
                ),
            ),
        )
    }

    @Test
    fun `영수증 조회가 실패하면 실패로 돌려주고 스스로 재시도하지 않는다`() {
        receiptHandler = { it.respond(503, "{}") }
        assertThat(adapter.fetchReceipts(listOf("t-1"))).isEqualTo(InboxPushReceiptResult.Failed("HTTP_503"))

        receiptHandler = { it.close() }
        assertThat(adapter.fetchReceipts(listOf("t-1"))).isEqualTo(InboxPushReceiptResult.Failed("REQUEST_FAILED"))

        receiptHandler = { it.respond(200, """{"data":[]}""") }
        assertThat(adapter.fetchReceipts(listOf("t-1"))).isEqualTo(InboxPushReceiptResult.Failed("MALFORMED_RESPONSE"))

        assertThat(receiptBodies).hasSize(3)
    }

    private fun adapterFor(port: Int) =
        ExpoInboxPushProviderAdapter(
            ExpoPushClient(
                expoPushUrl = "http://127.0.0.1:$port/send",
                expoAccessToken = null,
                expoReceiptsUrl = "http://127.0.0.1:$port/receipts",
            ),
        )

    private fun message(
        token: String,
        expiresAt: Instant = Instant.parse("2026-12-29T04:00:00Z"),
    ) = InboxPushMessage(
        token = token,
        title = "제목",
        body = "본문",
        data = mapOf("type" to "COFFEE_CHAT_REQUEST_RECEIVED", "targetId" to 31L),
        expiresAt = expiresAt,
    )

    private fun HttpExchange.respond(
        status: Int,
        body: String,
    ) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
