package core.application.coffeeChat.setting.application.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.Locale

class CoffeeChatClockTimeTest {
    @Test
    fun `시각 표기는 서버 기본 로케일과 무관하게 입력 파서가 받는 ASCII 숫자 HH mm 이다`() {
        val original = Locale.getDefault()
        try {
            // 숫자를 아라비아-인도 숫자로 쓰는 로케일. 로케일을 고정하지 않으면 "%02d" 가 이 숫자로 찍힌다.
            Locale.setDefault(Locale.forLanguageTag("ar-SA-u-nu-arab"))
            assertThat("%02d".format(9)).describedAs("기본 로케일이 숫자 표기를 바꾸는 환경인지").isNotEqualTo("09")

            assertThat(CoffeeChatClockTime.format(0)).isEqualTo("00:00")
            assertThat(CoffeeChatClockTime.format(9 * 60 + 30)).isEqualTo("09:30")
            assertThat(CoffeeChatClockTime.format(23 * 60 + 30)).isEqualTo("23:30")
            assertThat(CoffeeChatClockTime.format(24 * 60)).isEqualTo("24:00")
            // 응답으로 내보낸 표기를 그대로 다시 보내도 같은 값으로 읽힌다.
            (0..24 * 60 step 30).forEach { minute ->
                assertThat(CoffeeChatClockTime.parse(CoffeeChatClockTime.format(minute))).isEqualTo(minute)
            }
        } finally {
            Locale.setDefault(original)
        }
    }
}
