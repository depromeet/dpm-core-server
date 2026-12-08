package core.application.rollingPaper.presentation.annotation

import io.swagger.v3.oas.annotations.Parameter

/**
 * 비로그인도 허용하는 롤페 API 용 선택적 요청자. 토큰이 없거나 익명이면 null,
 * 있으면 [CurrentRollingPaperPrincipal] 과 같은 규칙(subject_type)으로 회원·외부인을 구분해 주입한다.
 *
 * 외부인 토큰 id 를 회원 id 로 오인하지 않도록 `MemberId` 가 아닌 principal 로 받는다(#802).
 */
@Parameter(hidden = true)
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class CurrentRollingPaperPrincipalOrNull
