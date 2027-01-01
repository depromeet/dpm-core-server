package core.application.coffeeChat.setting.application.service

import java.util.Locale

/** API 의 "HH:mm" 문자열과 도메인이 쓰는 자정 기준 분 사이를 오간다. 값은 KST 벽시계 시각이다. */
object CoffeeChatClockTime {
    private val FORMAT = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")
    private const val END_OF_DAY = "24:00"
    private const val END_OF_DAY_MINUTE = 24 * 60

    /**
     * "HH:mm"(00:00 ~ 23:59) 과 하루의 끝을 뜻하는 "24:00" 을 자정 기준 분으로 바꾼다. 형식이 다르면 null.
     * "24:00" 을 끝 시각에만 허용하는 것은 도메인 검증이 맡는다.
     */
    fun parse(text: String): Int? {
        if (text == END_OF_DAY) return END_OF_DAY_MINUTE
        val match = FORMAT.matchEntire(text) ?: return null
        val (hour, minute) = match.destructured
        return hour.toInt() * 60 + minute.toInt()
    }

    /**
     * 자정 기준 분을 "HH:mm" 으로 바꾼다. 1440 은 "24:00" 이다.
     * 서버 기본 로케일에 따라 숫자 표기가 달라지지 않도록 로케일을 고정해, [parse] 가 받는 것과 같은 ASCII 숫자만 쓴다.
     */
    fun format(minuteOfDay: Int): String = String.format(Locale.ROOT, "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)
}
