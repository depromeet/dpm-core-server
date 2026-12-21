package core.domain.memberProfile.place.exception

/**
 * NCloud API Hub 호출 실패 시 persistence 레이어에서 throw하는 도메인 예외.
 * service 레이어에서 PlaceExceptionCode 기반 BusinessException으로 변환한다.
 *
 * body 는 디버깅용으로만 필드에 보관하며 message 에 노출하지 않는다.
 * 외부 API 응답에 인증 메타데이터·API 키 ID 등이 섞여 로그로 샐 수 있기 때문.
 */
class NaverApiException(
    val statusCode: Int,
    val body: String,
) : RuntimeException("Naver API call failed: status=$statusCode")
