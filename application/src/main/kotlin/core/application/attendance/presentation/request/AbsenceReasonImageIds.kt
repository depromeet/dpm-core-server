package core.application.attendance.presentation.request

import core.application.attendance.application.exception.InvalidAbsenceReasonImageException
import core.domain.image.vo.ImageId

const val ABSENCE_REASON_IMAGE_IDS_DESCRIPTION =
    "증빙 이미지 id (POST /v3/images/uploads/{uploadId}/complete 로 받은 본인 이미지). 저장 결과에 한 장 이상 필요(ATTENDANCE-400-07). " +
        "생략/null: 기존 첨부 유지(첨부가 없는 사유서는 400), []: 400, 값: 이 순서로 교체. " +
        "같은 id 중복은 ATTENDANCE-400-05, 내용이 같은 이미지 중복은 ATTENDANCE-400-08, 다른 사유서에 붙은 이미지는 409"

/** JSON 배열 안의 null 은 Kotlin 타입으로 막히지 않으므로 여기서 400 으로 거절한다. 양수·중복 검사는 서비스가 한다. */
internal fun toAbsenceReasonImageIds(imageIds: List<Long?>): List<ImageId> =
    imageIds.map { ImageId(it ?: throw InvalidAbsenceReasonImageException()) }
