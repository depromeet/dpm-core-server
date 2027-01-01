package core.application.coffeeChat.setting.presentation.response

import core.application.coffeeChat.setting.application.service.CoffeeChatClockTime
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import io.swagger.v3.oas.annotations.media.Schema
import java.time.DayOfWeek

@Schema(description = "커피챗 가능한 시간 한 줄")
data class CoffeeChatAvailableTimeResponse(
    @field:Schema(description = "요일 목록. 월요일부터 일요일 순서로 정렬된다")
    val daysOfWeek: List<DayOfWeek>,
    @field:Schema(description = "시작 시각. KST 기준 HH:mm", example = "19:00")
    val startTime: String,
    @field:Schema(description = "끝 시각. KST 기준 HH:mm. 하루의 끝은 24:00 으로 내려간다", example = "21:30")
    val endTime: String,
    @field:Schema(description = "메모. 없으면 null", example = "강남역 근처면 좋아요", nullable = true)
    val memo: String?,
) {
    companion object {
        fun from(time: CoffeeChatAvailableTime): CoffeeChatAvailableTimeResponse =
            CoffeeChatAvailableTimeResponse(
                daysOfWeek = time.daysOfWeek.sorted(),
                startTime = CoffeeChatClockTime.format(time.startMinute),
                endTime = CoffeeChatClockTime.format(time.endMinute),
                memo = time.memo,
            )
    }
}
