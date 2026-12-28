package core.domain.memberProfile.businessCard.port.outbound

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard

interface BusinessCardPersistencePort {
    /** 회원의 명함. 등록한 적이 없으면 null. 관심사는 저장한 순서대로 담긴다. */
    fun findByMemberId(memberId: MemberId): BusinessCard?

    /**
     * 회원의 명함을 주어진 내용으로 저장한다. 없으면 만들고, 있으면 소속·소개를 덮어쓰고 관심사를 전부 교체한다.
     * 같은 회원의 저장 요청이 동시에 와도 명함은 하나만 남고 마지막에 처리된 요청의 내용이 된다.
     * 서로 다른 회원의 저장이 서로를 막지 않도록 READ_COMMITTED 트랜잭션 안에서 호출한다.
     */
    fun save(card: BusinessCard): BusinessCard
}
