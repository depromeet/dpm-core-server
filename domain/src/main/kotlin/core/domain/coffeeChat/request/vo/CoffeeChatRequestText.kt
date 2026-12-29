package core.domain.coffeeChat.request.vo

/** 유니코드 코드포인트 수. 이모지 한 개처럼 UTF-16 두 단위로 적는 글자를 한 글자로 센다. */
internal fun String.codePointLength(): Int = codePointCount(0, length)

/**
 * 짝이 없는 UTF-16 서로게이트가 있는지. 상위 서로게이트 바로 뒤에 하위 서로게이트가 오지 않거나,
 * 하위 서로게이트가 혼자 있으면 true 다.
 *
 * 이런 문자열은 올바른 유니코드 글자가 아니라 UTF-8 로 옮길 수 없다. DB 에 넣으면 드라이버가 그 자리를 다른 글자로
 * 바꿔 저장해 보낸 값과 저장된 값이 달라지므로, 저장하기 전에 입력 오류로 거절한다.
 */
internal fun String.hasUnpairedSurrogate(): Boolean {
    var index = 0
    while (index < length) {
        val char = this[index]
        when {
            char.isHighSurrogate() -> {
                if (index + 1 >= length || !this[index + 1].isLowSurrogate()) return true
                index += 2
            }
            char.isLowSurrogate() -> return true
            else -> index++
        }
    }
    return false
}
