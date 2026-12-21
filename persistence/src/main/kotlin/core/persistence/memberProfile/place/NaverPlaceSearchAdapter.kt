package core.persistence.memberProfile.place

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import core.domain.memberProfile.place.exception.NaverApiException
import core.domain.memberProfile.place.port.outbound.NaverPlaceSearchPort
import core.domain.memberProfile.place.vo.PlaceResult
import io.netty.channel.ChannelOption
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.netty.http.client.HttpClient
import java.net.URLEncoder
import java.time.Duration

@Component
class NaverPlaceSearchAdapter(
    @Value("\${ncloud.api-key-id}")
    private val apiKeyId: String,
    @Value("\${ncloud.api-key}")
    private val apiKey: String,
) : NaverPlaceSearchPort {
    private val webClient: WebClient =
        WebClient
            .builder()
            .baseUrl(BASE_URL)
            .clientConnector(
                ReactorClientHttpConnector(
                    HttpClient
                        .create()
                        .responseTimeout(RESPONSE_TIMEOUT)
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MS),
                ),
            ).defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .build()

    override fun search(query: String): List<PlaceResult> {
        val response =
            try {
                webClient
                    .get()
                    .uri { builder ->
                        builder
                            .path("/search/v1/local")
                            .queryParam("query", query)
                            .queryParam("display", DISPLAY_SIZE)
                            .build()
                    }.header("X-NCP-APIGW-API-KEY-ID", apiKeyId)
                    .header("X-NCP-APIGW-API-KEY", apiKey)
                    .retrieve()
                    .bodyToMono(NaverLocalSearchResponse::class.java)
                    .block(BLOCK_TIMEOUT)
            } catch (e: WebClientResponseException) {
                throw NaverApiException(
                    statusCode = e.statusCode.value(),
                    body = e.responseBodyAsString,
                )
            } catch (e: RuntimeException) {
                // Timeout(IllegalStateException), ConnectException, DecodingException 등
                // 설계 문서의 502 계약을 지키기 위해 모두 NaverApiException 으로 통일한다.
                throw NaverApiException(
                    statusCode = 0,
                    body = "network/parse error: ${e.javaClass.simpleName}",
                )
            }

        return response?.items?.map { it.toPlaceResult() } ?: emptyList()
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class NaverLocalSearchResponse(
        @JsonProperty("items") val items: List<NaverPlaceItem>? = null,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class NaverPlaceItem(
        @JsonProperty("title") val title: String = "",
        @JsonProperty("link") val link: String = "",
        @JsonProperty("address") val address: String = "",
        @JsonProperty("roadAddress") val roadAddress: String = "",
    ) {
        fun toPlaceResult(): PlaceResult {
            val name = title.replace(HTML_TAG_REGEX, "")
            val resolvedAddress = roadAddress.ifBlank { address }
            val naverMapUrl =
                if (link.isNotBlank()) {
                    link
                } else {
                    MAP_FALLBACK_URL_PREFIX + URLEncoder.encode(name, Charsets.UTF_8)
                }
            return PlaceResult(
                name = name,
                address = resolvedAddress,
                naverMapUrl = naverMapUrl,
            )
        }
    }

    companion object {
        private const val BASE_URL = "https://naverapihub.apigw.ntruss.com"
        private const val DISPLAY_SIZE = 5
        private const val CONNECT_TIMEOUT_MS = 2_000
        private val RESPONSE_TIMEOUT = Duration.ofSeconds(3)
        private val BLOCK_TIMEOUT = Duration.ofSeconds(5)
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private const val MAP_FALLBACK_URL_PREFIX = "https://map.naver.com/p/search/"
    }
}
