package core.application.rollingPaper.application.service

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class RollingPaperQueryService(
    private val eventProperties: RollingPaperEventProperties,
    private val clock: Clock,
) {
    /**
     * 이벤트 기간·상태. status 는 저장하지 않고 요청 시점 서버 시각으로 계산한다([start, end) 구간).
     * now 를 한 번만 구해 status 계산과 serverNow 응답에 같은 값을 쓴다(경계 순간에 둘이 어긋나지 않도록).
     */
    fun getEvent(): RollingPaperEventResponse {
        val now = clock.instant()
        val period = eventProperties.period
        return RollingPaperEventResponse(
            startAt = period.startAt,
            endAt = period.endAt,
            status = period.statusAt(now),
            serverNow = now,
        )
    }
}
