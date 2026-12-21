package core.domain.rollingPaper.enums

/**
 * 롤페와 함께 초대장(gift) **저장 상태**(#832, 보내는 쪽 #836).
 *
 * - [DRAFT]: 링크(token) 발급만 된 상태. 공유 완료 확인 전이라 보낸 탭에 보이지 않는다.
 * - [SENT]: 작성 화면에서 '완료' 후 공유 완료를 확인한 상태. 이때부터 보낸 탭에 '대기 중'으로 표시된다.
 * - [CLAIMED]: 받는 사람이 링크로 받아간 상태(받기 구현은 다음 PR). 이후 실제 롤페로 전환된다.
 *
 * 미리보기 표시 상태([RollingPaperGiftPreviewStatus])와는 다른 개념이다.
 */
enum class RollingPaperGiftStatus {
    DRAFT,
    SENT,
    CLAIMED,
}
