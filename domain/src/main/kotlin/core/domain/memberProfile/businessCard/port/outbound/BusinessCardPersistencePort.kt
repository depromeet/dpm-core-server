package core.domain.memberProfile.businessCard.port.outbound

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard

interface BusinessCardPersistencePort {
    /**
     * 회원의 명함. 등록한 적이 없으면 null. 관심사는 저장한 순서대로 담긴다.
     *
     * 디퍼 목록(#856) 연동 조건: 목록에는 명함을 등록한 회원만 노출해야 한다. 미등록 회원이 목록에 뜨면
     * 그 회원의 명함 상세 조회가 BUSINESS_CARD-404-01 이 된다. 목록 쿼리는 이 메서드를 회원마다 부르지 말고
     * 현재 기수 활동 회원 조건에 "명함을 등록한 회원"을 더해 한 번에 거른다.
     */
    fun findByMemberId(memberId: MemberId): BusinessCard?

    /**
     * 회원의 명함을 주어진 내용으로 저장한다. 없으면 만들고, 있으면 소속·소개를 덮어쓰고 관심사를 전부 교체한다.
     * 같은 회원의 저장 요청이 동시에 와도 명함은 하나만 남고 마지막에 처리된 요청의 내용이 된다.
     *
     * 호출 전에 같은 트랜잭션에서 회원 행을 잠그고(MemberProfilePersistencePort.lockProfile) 저장 자격을 확인해야 한다.
     * 이 잠금이 같은 회원의 저장을 한 줄로 세우고, 회원 영구 삭제·활동 정지와의 순서를 정한다.
     * 서로 다른 회원의 최초 저장끼리 교착이 나지 않도록 READ_COMMITTED 트랜잭션 안에서 호출한다.
     */
    fun save(card: BusinessCard): BusinessCard
}
