package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.persistence.coffeeChat.request.repository.CoffeeChatMyRequestRepository
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

/**
 * 내 커피챗 목록 조회 MySQL 통합 테스트 전용 컨텍스트.
 *
 * 신청 생성·응답 통합 테스트의 컨텍스트([CoffeeChatRequestMySqlIntegrationTestApplication])를 그대로 올리고
 * 목록 조회 저장소(jOOQ)와 서비스만 더한다. 신청 생성·수락·거절·철회로 만든 상태를 같은 데이터에서 목록으로 읽기 위해서다.
 */
@Configuration(proxyBeanMethods = false)
@Import(
    CoffeeChatRequestMySqlIntegrationTestApplication::class,
    CoffeeChatMyRequestRepository::class,
    CoffeeChatMyRequestQueryService::class,
)
class CoffeeChatMyRequestMySqlIntegrationTestApplication
