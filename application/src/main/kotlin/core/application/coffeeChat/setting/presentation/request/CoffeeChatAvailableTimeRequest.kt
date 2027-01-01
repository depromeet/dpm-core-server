package core.application.coffeeChat.setting.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull
import java.time.DayOfWeek

@Schema(description = "커피챗 가능한 시간 한 줄. 선택한 요일마다 같은 시간대가 반복된다")
data class CoffeeChatAvailableTimeRequest(
    @field:NotNull(message = "daysOfWeek 는 필수입니다")
    @field:Schema(description = "요일 목록. 하나 이상이어야 하고 같은 요일을 두 번 넣을 수 없다")
    val daysOfWeek: List<DayOfWeek?>?,
    @field:NotNull(message = "startTime 은 필수입니다")
    @field:Schema(description = "시작 시각. KST 기준 HH:mm(00:00 ~ 23:30), 30분 단위", example = "19:00")
    val startTime: String?,
    @field:NotNull(message = "endTime 은 필수입니다")
    @field:Schema(
        description =
            "끝 시각. KST 기준 HH:mm, 30분 단위. 시작 시각보다 늦어야 한다. " +
                "하루의 끝은 24:00 으로 보낸다(23:30 ~ 24:00 가능). 자정을 넘는 구간은 받지 않는다",
        example = "21:30",
    )
    val endTime: String?,
    @field:Schema(
        description = "메모. 없으면 null. 255자 이하(이모지도 한 글자로 센다)",
        example = "강남역 근처면 좋아요",
        nullable = true,
    )
    val memo: String? = null,
)
