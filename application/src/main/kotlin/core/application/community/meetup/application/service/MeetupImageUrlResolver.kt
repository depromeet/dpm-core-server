package core.application.community.meetup.application.service

import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Component

/**
 * 모임 대표 이미지 URL 해석자.
 *
 * 공통 이미지 조회 API(`GET /v3/images/{id}`)는 소유자 또는 운영진만 짧은 presigned URL 을 받는다.
 * 모임 상세·목록에서는 **다른 멤버가 개설한 모임의 사진**을 모든 참여자/비참여자가 보여야 하므로,
 * 현재 API 범위로는 안전한 공유 URL 생성이 불가능하다 → **일단 식별자 기반 상대 경로**(`/v3/images/{imageId}`)를 돌려준다.
 * 클라이언트는 이 경로를 자신의 인증 헤더로 호출해 presigned URL 을 받아 렌더링한다.
 *
 * 비소유자 공개 열람 경로는 별도 Follow-up (공개 preview URL 정책 또는 모임 전용 이미지 관계 테이블).
 */
@Component
class MeetupImageUrlResolver {
    /**
     * 모임의 대표 이미지 ID 로부터 응답용 URL 을 만든다. id 가 null 이면 null 반환.
     * 현재는 서버가 완성 URL 을 만들지 않고, 클라이언트가 재호출할 상대 경로를 돌려준다.
     */
    fun resolveUrl(
        imageId: ImageId?,
        @Suppress("UNUSED_PARAMETER") viewerMemberId: MemberId?,
    ): String? = imageId?.let { "/v3/images/${it.value}" }
}
