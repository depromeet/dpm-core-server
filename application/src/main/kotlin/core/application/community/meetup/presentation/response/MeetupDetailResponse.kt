package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "모임 상세 응답 (GET /meetups/{id})")
data class MeetupDetailResponse(
    val meetupId: Long,
    @field:Schema(description = "MeetupCategory enum .name")
    val category: String,
    val title: String,
    val description: String,
    @field:Schema(description = "Asia/Seoul ISO-8601 오프셋 없음")
    val meetAt: LocalDateTime,
    val place: MeetupPlaceResponse,
    val placeDetail: String? = null,
    val capacity: Int,
    val participantCount: Int,
    val representativeImageUrl: String? = null,
    @field:Schema(description = "MeetupStatus enum .name")
    val status: String,
    val hostMemberId: Long,
    val participants: List<MeetupParticipantRef>,
    @field:Schema(description = "MeetupViewerRole enum .name — HOST/PARTICIPANT/GUEST")
    val viewerRole: String,
    val isJoined: Boolean,
    val openChat: MeetupOpenChatResponse,
    val canceledAt: LocalDateTime? = null,
)

@Schema(description = "모임 장소 응답")
data class MeetupPlaceResponse(
    val name: String,
    val address: String,
    @field:Schema(description = "빈 문자열이면 네이버 링크 없음(직접 입력 장소). 표시 전용")
    val naverMapUrl: String,
)

@Schema(description = "모임 참여자 식별자 — 프로필은 별도 멤버 API 로 조회한다")
data class MeetupParticipantRef(
    val memberId: Long,
    val joinedAt: LocalDateTime,
)

@Schema(description = "오픈채팅 정보")
data class MeetupOpenChatResponse(
    @field:Schema(description = "개설자이거나 참여 확정 멤버만 true")
    val isVisible: Boolean,
    @field:Schema(description = "링크 등록 여부")
    val isRegistered: Boolean,
    @field:Schema(description = "isVisible && isRegistered 일 때만 노출, 그 외 null")
    val link: String? = null,
)
