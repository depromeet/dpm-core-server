package core.domain.community.meetup.vo

/**
 * 카카오 오픈채팅 링크.
 * - https:// 로 시작해야 한다.
 * - 500자 이내(DB 컬럼 길이와 일치).
 * - 현재는 형식 검증만 수행하며 도메인 화이트리스트는 두지 않는다.
 */
@JvmInline
value class OpenChatLink(
    val value: String,
) {
    init {
        require(value.isNotBlank()) { "오픈채팅 링크는 공백일 수 없습니다" }
        require(value.length <= MAX_LENGTH) { "오픈채팅 링크는 $MAX_LENGTH 자 이내여야 합니다" }
        require(value.startsWith("https://")) { "오픈채팅 링크는 https:// 로 시작해야 합니다" }
    }

    override fun toString(): String = value

    companion object {
        const val MAX_LENGTH = 500
    }
}
