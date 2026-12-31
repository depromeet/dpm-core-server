package core.domain.coffeeChat.deeper.port.outbound

import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId

/**
 * 커피챗을 열어둔 디퍼 목록 조회 포트.
 *
 * 노출 대상(모두 만족)
 * - [cohortId] 기수 활동 회원. 디퍼 프로필 카드·명함·커피챗 설정과 같은 자격 기준이다
 *   (삭제되지 않은 ACTIVE 회원, 그 기수 소속, 그 기수 역할 보유, 그 기수 활동 상태 ACTIVE).
 * - [cohortId] 기수의 커피챗 설정이 열려 있다. 이전 기수에서 열어 둔 설정은 보지 않는다.
 * - 명함을 등록했고 공개로 두었다. 목록에 뜬 회원의 명함 상세가 BUSINESS_CARD-404-01 이 되지 않게 하는 조건이다.
 * - [viewerId] 본인이 아니다.
 * - QA(@dpm.test) 계정이 아니다. 자격이 아니라 사람이 보는 목록에서만 거는 표시용 필터다(롤링페이퍼 받는 사람 목록과 같다).
 *
 * 순서
 * - [part] 가 null(전체)이면 [core.domain.coffeeChat.deeper.vo.CoffeeChatDeeperPartRotation] 의 순서로 파트를 한 명씩 번갈아 노출한다.
 *   파트 안에서는 회원 ID 오름차순이다. 파트가 없는 회원은 다섯 파트의 순환이 모두 끝난 뒤에 회원 ID 오름차순으로 이어진다.
 * - [part] 를 주면 그 파트만 회원 ID 오름차순으로 준다.
 * - 파트는 저장된 값이 파트 이름과 정확히 같을 때만 그 파트로 본다(대소문자 구분). 디퍼 프로필 카드·명함 응답과 같은 기준이다.
 *
 * 목록과 전체 수는 이 포트 한 곳에서 같은 조건으로 읽는다. 행마다 따로 조회하지 않는다.
 * 조회할 때마다 그 시점의 대상으로 순번을 다시 매기므로, 페이지를 넘기는 사이에 누군가 커피챗을 열거나 닫으면
 * 같은 회원이 두 번 보이거나 한 명이 빠질 수 있다. 고정된 스냅샷은 만들지 않는다.
 */
interface CoffeeChatDeeperPersistencePort {
    /** [offset] 번째(0부터)부터 최대 [limit] 명과, 같은 조건의 전체 인원 수. */
    fun findOpenDeepers(
        cohortId: CohortId,
        viewerId: MemberId,
        part: MemberPart?,
        offset: Long,
        limit: Int,
    ): CoffeeChatDeeperPage
}
