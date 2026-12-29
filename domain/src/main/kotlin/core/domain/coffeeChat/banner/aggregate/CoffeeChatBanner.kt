package core.domain.coffeeChat.banner.aggregate

import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import java.net.URI
import java.time.Instant

/**
 * 커피챗 홈에 기수별로 노출하는 이벤트 배너. 이미지·문구·이동 링크와 노출 기간을 가진다.
 *
 * 노출 기간은 시작 시각을 포함하고 종료 시각을 포함하지 않는다([startAt] <= 현재 < [endAt]).
 * [displayOrder] 는 운영진이 정하는 표시 순서이며 값이 작을수록 먼저 노출한다.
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
        requireValid(text, linkUrl, startAt, endAt, displayOrder)
        this.imageId = imageId
        this.text = text
        this.linkUrl = linkUrl
        this.startAt = startAt
        this.endAt = endAt
        this.displayOrder = displayOrder
        this.updatedAt = now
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

        private const val LINK_SCHEME = "https"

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
            requireValid(text, linkUrl, startAt, endAt, displayOrder)
            return CoffeeChatBanner(
                cohortId = cohortId,
                imageId = imageId,
                text = text,
                linkUrl = linkUrl,
                startAt = startAt,
                endAt = endAt,
                displayOrder = displayOrder,
                createdAt = now,
                updatedAt = now,
            )
        }

        /** VARCHAR 는 문자 수 기준이라 UTF-16 길이가 아니라 코드 포인트로 센다. */
        fun isValidText(text: String): Boolean =
            text.isNotBlank() && text.codePointCount(0, text.length) <= MAX_TEXT_LENGTH

        /**
         * 이동 링크는 호스트가 있는 https 절대 URL 만 받는다.
         * 다른 스킴(http, javascript, 앱 전용 스킴 등)과 사용자 정보가 섞인 주소(https://a@b)는 받지 않는다.
         */
        fun isValidLinkUrl(linkUrl: String): Boolean {
            if (linkUrl.isBlank() || linkUrl.length > MAX_LINK_URL_LENGTH) return false
            if (linkUrl.any { it.isWhitespace() || it.isISOControl() }) return false
            val uri = runCatching { URI(linkUrl) }.getOrNull() ?: return false
            return LINK_SCHEME.equals(uri.scheme, ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null
        }

        fun isValidPeriod(
            startAt: Instant,
            endAt: Instant,
        ): Boolean = startAt.isBefore(endAt)

        /** 표시 순서는 0 이상만 받는다. 기획에서 정한 범위가 아니라 정렬 값을 단순하게 유지하려는 기술적 제한이다. */
        fun isValidDisplayOrder(displayOrder: Int): Boolean = displayOrder >= 0

        private fun requireValid(
            text: String,
            linkUrl: String,
            startAt: Instant,
            endAt: Instant,
            displayOrder: Int,
        ) {
            require(isValidText(text)) { "text must not be blank and must be at most $MAX_TEXT_LENGTH characters" }
            require(isValidLinkUrl(linkUrl)) { "linkUrl must be an https url" }
            require(isValidPeriod(startAt, endAt)) { "startAt must be before endAt" }
            require(isValidDisplayOrder(displayOrder)) { "displayOrder must not be negative" }
        }
    }
}
