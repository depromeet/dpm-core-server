package core.application.community.meetup.application.service

import core.domain.community.meetup.vo.MeetupId
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/**
 * 모임 공유 딥링크 생성기.
 * 환경변수 `COMMUNITY_MEETUP_SHARE_BASE_URL` (기본: https://dpm.com/community/meetups) 에 `{meetupId}` 를 붙여 돌려준다.
 * 앱 미설치 시 웹 미리보기로 fallback 되도록 라우팅은 FE 쪽 라우터에서 처리한다.
 */
@Component
class MeetupShareUrlResolver(
    @Value("\${community.meetup.share-base-url:https://dpm.com/community/meetups}")
    private val baseUrl: String,
) {
    fun shareUrl(meetupId: MeetupId): String = "$baseUrl/${meetupId.value}"
}
