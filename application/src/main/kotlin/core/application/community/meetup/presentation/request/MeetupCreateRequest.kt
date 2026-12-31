package core.application.community.meetup.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

/**
 * 모임 개설 요청.
 * place 는 네이버 장소 검색 결과(또는 직접 입력)와 동일한 3필드.
 * 유효성(글자 수, 과거 일시, URL https:// 등)은 도메인/서비스에서 검증한다.
 */
@Schema(description = "모임 개설 요청")
data class MeetupCreateRequest(
    @field:Schema(
        description = "모임 카테고리",
        allowableValues = ["CAREER", "STUDY_WORK", "FOOD_SOCIAL", "SPORTS_HOBBY"],
    )
    val category: String,
    @field:Schema(description = "모임명(1~20자, 공백만 불가)")
    val title: String,
    @field:Schema(description = "모임 소개(1~500자, 공백만 불가)")
    val description: String,
    @field:Schema(description = "모임 일시 (Asia/Seoul, ISO-8601 오프셋 없음, 과거 불가)")
    val meetAt: LocalDateTime,
    @field:Schema(description = "장소. 네이버 검색 결과의 3필드 또는 직접 입력(name 만 필수)")
    val place: MeetupPlaceRequest,
    @field:Schema(description = "상세 위치 (선택)")
    val placeDetail: String? = null,
    @field:Schema(description = "전체 인원 (개설자 포함, 기본 4)")
    val capacity: Int,
    @field:Schema(description = "대표 이미지 ID (공통 이미지 업로드 API 로 선업로드 후 받은 값, 선택)")
    val representativeImageId: Long? = null,
)

@Schema(description = "모임 장소(네이버 장소 검색 응답 3필드 or 직접 입력)")
data class MeetupPlaceRequest(
    @field:Schema(description = "장소 이름(필수, 1~200자)")
    val name: String,
    @field:Schema(description = "주소(네이버 결과면 roadAddress || address, 직접 입력이면 빈 문자열 허용)")
    val address: String = "",
    @field:Schema(description = "네이버 지도 URL(네이버 결과면 link, 직접 입력이면 빈 문자열 허용). 서버는 표시만 하고 자동 네비게이션에 사용하지 않는다")
    val naverMapUrl: String = "",
)
