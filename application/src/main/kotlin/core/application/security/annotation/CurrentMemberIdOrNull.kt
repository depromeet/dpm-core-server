package core.application.security.annotation

import io.swagger.v3.oas.annotations.Parameter

/**
 * 비로그인 허용 엔드포인트용 선택적 로그인 식별자.
 * 토큰이 있으면 [core.domain.member.vo.MemberId], 토큰이 없거나 익명이면 null 을 주입한다([CurrentMemberId] 는 없으면 401).
 * 잘못된 쿠키로 필터 단계에서 401 이 나는 문제(#571)는 이 리졸버 범위 밖이다(로그인 이슈에서 처리).
 */
@Parameter(hidden = true)
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class CurrentMemberIdOrNull
