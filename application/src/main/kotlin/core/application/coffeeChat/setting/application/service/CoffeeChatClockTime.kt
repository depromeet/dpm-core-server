package core.application.coffeeChat.setting.application.service

/** API 의 "HH:mm" 문자열과 도메인이 쓰는 자정 기준 분 사이를 오간다. 값은 KST 벽시계 시각이다. */
object CoffeeChatClockTime {
    private val FORMAT = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

    /** "HH:mm"(00:00 ~ 23:59) 을 자정 기준 분으로 바꾼다. 형식이 다르면 null. */
    fun parse(text: String): Int? {
        val match = FORMAT.matchEntire(text) ?: return null
        val (hour, minute) = match.destructured
        return hour.toInt() * 60 + minute.toInt()
    }

    fun format(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
}
