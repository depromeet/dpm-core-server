package core.application.community.meetup.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

/**
 * 모임 수정 요청(PATCH). 모든 필드 optional — null 은 미수정.
 */
@Schema(description = "모임 수정 요청(모든 필드 optional, null 은 미수정)")
data class MeetupUpdateRequest(
    val title: String? = null,
    val description: String? = null,
    @field:Schema(description = "Asia/Seoul ISO-8601 오프셋 없음")
    val meetAt: LocalDateTime? = null,
    val place: MeetupPlaceRequest? = null,
    val placeDetail: String? = null,
    val capacity: Int? = null,
    val representativeImageId: Long? = null,
)
