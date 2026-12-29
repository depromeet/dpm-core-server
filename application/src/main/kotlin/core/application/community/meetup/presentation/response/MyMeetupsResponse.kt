package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "내 모임 응답 (GET /meetups/my)")
data class MyMeetupsResponse(
    @field:Schema(description = "요청한 필터와 무관하게 내 예정 모임 총 개수")
    val upcomingCount: Int,
    @field:Schema(description = "내 지난 모임 총 개수")
    val pastCount: Int,
    val meetups: List<MyMeetupSummaryResponse>,
) {
    /** period 필터 적용 후 반환된 건수. 빈 상태 판단은 meetups.isEmpty(). */
    val totalElements: Int
        get() = meetups.size
}

@Schema(description = "내 모임 요약 아이템")
data class MyMeetupSummaryResponse(
    val meetupId: Long,
    @field:Schema(description = "MeetupCategory enum .name")
    val category: String,
    val title: String,
    @field:Schema(description = "Asia/Seoul ISO-8601 오프셋 없음")
    val meetAt: LocalDateTime,
    val placeName: String,
    val participantCount: Int,
    val capacity: Int,
    @field:Schema(description = "MeetupStatus enum .name")
    val status: String,
    val representativeImageUrl: String? = null,
    @field:Schema(description = "MeetupViewerRole enum .name — HOST/PARTICIPANT")
    val myRole: String,
    val isCanceled: Boolean,
)
