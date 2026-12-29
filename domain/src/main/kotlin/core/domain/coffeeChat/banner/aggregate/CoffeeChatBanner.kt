package core.domain.coffeeChat.banner.aggregate

import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import java.net.URI
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 커피챗 홈에 기수별로 노출하는 이벤트 배너. 이미지·문구·이동 링크와 노출 기간을 가진다.
 *
 * 노출 기간은 시작 시각을 포함하고 종료 시각을 포함하지 않는다([startAt] <= 현재 < [endAt]).
 * [displayOrder] 는 운영진이 정하는 표시 순서이며 값이 작을수록 먼저 노출한다. 값의 범위는 제한하지 않는다.
 *
 * 시각은 저장 컬럼(DATETIME(6))과 같은 마이크로초 단위로 맞춰 가진다. 그보다 작은 단위는 버린다.
 */
class CoffeeChatBanner(
    val id: CoffeeChatBannerId? = null,
    val cohortId: CohortId,
    imageId: ImageId,
    text: String,
    linkUrl: String,
    startAt: Instant,
    endAt: Instant,
    displayOrder: Int,
    val createdAt: Instant,
    updatedAt: Instant,
) {
    var imageId: ImageId = imageId
        private set

    var text: String = text
        private set

    var linkUrl: String = linkUrl
        private set

    var startAt: Instant = startAt
        private set

    var endAt: Instant = endAt
        private set

    var displayOrder: Int = displayOrder
        private set

    var updatedAt: Instant = updatedAt
        private set

    fun isVisibleAt(now: Instant): Boolean = !now.isBefore(startAt) && now.isBefore(endAt)

    fun belongsTo(cohortId: CohortId): Boolean = this.cohortId == cohortId

    fun update(
        imageId: ImageId,
        text: String,
        linkUrl: String,
        startAt: Instant,
        endAt: Instant,
        displayOrder: Int,
        now: Instant,
    ) {
        requireValid(text, linkUrl, startAt, endAt)
        this.imageId = imageId
        this.text = text
        this.linkUrl = linkUrl
        this.startAt = toStoredPrecision(startAt)
        this.endAt = toStoredPrecision(endAt)
        this.displayOrder = displayOrder
        this.updatedAt = toStoredPrecision(now)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CoffeeChatBanner) return false
        return id == other.id && cohortId == other.cohortId
    }

    override fun hashCode(): Int = 31 * (id?.hashCode() ?: 0) + cohortId.hashCode()

    override fun toString(): String =
        "CoffeeChatBanner(id=$id, cohortId=$cohortId, startAt=$startAt, endAt=$endAt, displayOrder=$displayOrder)"

    companion object {
        /** 문구 컬럼(VARCHAR(255)) 크기. 기획에서 정한 글자 수 제한이 아니라 저장 가능한 최대 길이(기술적 한도)다. */
        const val MAX_TEXT_LENGTH = 255

        /** 이동 링크 컬럼(VARCHAR(2048)) 크기. 기획에서 정한 값이 아니라 저장 가능한 최대 길이(기술적 한도)다. */
        const val MAX_LINK_URL_LENGTH = 2048

        /**
         * 노출 시각으로 받을 수 있는 범위. MySQL DATETIME 이 저장할 수 있는 범위(1000-01-01 ~ 9999-12-31)의 안쪽으로 잡았다.
         *
         * 하한은 그레고리력 전환(1582년) 이후의 값으로 둔다. 그 이전 시각은 JDBC 가 율리우스력 날짜로 바꿔 저장해
         * 날짜가 며칠 어긋나고, 율리우스력에만 있는 날짜(예: 1500-02-29)는 저장 자체가 실패한다.
         * 상한은 저장 시간대에 따라 날짜가 달라져도 넘지 않도록 하루 안쪽이다. 기획에서 정한 값이 아니라 기술적 한도다.
         */
        val MIN_PERIOD_AT: Instant = Instant.parse("1900-01-01T00:00:00Z")
        val MAX_PERIOD_AT: Instant = Instant.parse("9999-12-31T00:00:00Z")

        private const val LINK_SCHEME = "https"
        private const val PORT_UNSPECIFIED = -1
        private val LINK_PORT_RANGE = 1..65535

        fun create(
            cohortId: CohortId,
            imageId: ImageId,
            text: String,
            linkUrl: String,
            startAt: Instant,
            endAt: Instant,
            displayOrder: Int,
            now: Instant,
        ): CoffeeChatBanner {
            requireValid(text, linkUrl, startAt, endAt)
            return CoffeeChatBanner(
                cohortId = cohortId,
                imageId = imageId,
                text = text,
                linkUrl = linkUrl,
                startAt = toStoredPrecision(startAt),
                endAt = toStoredPrecision(endAt),
                displayOrder = displayOrder,
                createdAt = toStoredPrecision(now),
                updatedAt = toStoredPrecision(now),
            )
        }

        /** 저장 컬럼(DATETIME(6))이 담는 마이크로초 단위로 맞춘다. 저장 전 비교와 저장 후 비교가 같은 값을 보게 한다. */
        fun toStoredPrecision(instant: Instant): Instant = instant.truncatedTo(ChronoUnit.MICROS)

        /** VARCHAR 는 문자 수 기준이라 UTF-16 길이가 아니라 코드 포인트로 센다. */
        fun isValidText(text: String): Boolean =
            text.isNotBlank() && text.codePointCount(0, text.length) <= MAX_TEXT_LENGTH

        /**
         * 이동 링크는 호스트가 있는 https 절대 URL 만 받는다.
         * 다른 스킴(http, javascript, 앱 전용 스킴 등)과 사용자 정보가 섞인 주소(https://a@b)는 받지 않는다.
         * 포트는 생략하거나 1~65535 여야 한다.
         */
        fun isValidLinkUrl(linkUrl: String): Boolean {
            if (linkUrl.isBlank() || linkUrl.length > MAX_LINK_URL_LENGTH) return false
            if (linkUrl.any { it.isWhitespace() || it.isISOControl() }) return false
            val uri = runCatching { URI(linkUrl) }.getOrNull() ?: return false
            return LINK_SCHEME.equals(uri.scheme, ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                (uri.port == PORT_UNSPECIFIED || uri.port in LINK_PORT_RANGE)
        }

        /**
         * 저장되는 단위(마이크로초)로 맞춘 뒤에도 시작이 종료보다 빨라야 하고, 두 시각 모두 저장할 수 있는 범위 안이어야 한다.
         */
        fun isValidPeriod(
            startAt: Instant,
            endAt: Instant,
        ): Boolean =
            !startAt.isBefore(MIN_PERIOD_AT) &&
                !endAt.isAfter(MAX_PERIOD_AT) &&
                toStoredPrecision(startAt).isBefore(toStoredPrecision(endAt))

        private fun requireValid(
            text: String,
            linkUrl: String,
            startAt: Instant,
            endAt: Instant,
        ) {
            require(isValidText(text)) { "text must not be blank and must be at most $MAX_TEXT_LENGTH characters" }
            require(isValidLinkUrl(linkUrl)) { "linkUrl must be an https url" }
            require(isValidPeriod(startAt, endAt)) { "startAt must be before endAt within the storable range" }
        }
    }
}
