package core.application.rollingPaper.presentation.annotation

import io.swagger.v3.oas.annotations.Parameter

/**
 * 롤링페이퍼 API 에서 현재 요청자를 받는 파라미터용 어노테이션.
 *
 * 회원 토큰이면 [core.domain.rollingPaper.vo.RollingPaperPrincipal.Member], 외부인 토큰이면
 * [core.domain.rollingPaper.vo.RollingPaperPrincipal.External] 로 해석된다.
 * 인증되지 않았거나 알 수 없는 subject_type 이면 401.
 *
 * 회원 전용 API 는 기존 `@CurrentMemberId` 를 쓰고, 외부인도 통과시켜야 하는 롤페 API 에서만 쓴다.
 *
 * 다른 어노테이션([core.application.security.annotation.CurrentMemberId] 등)은 `security.annotation` 에 있지만,
 * 이 어노테이션은 롤페 기능 종료 시 리졸버·sealed 타입과 함께 일괄 삭제할 수 있도록 롤페 패키지 안에 둔다.
 */
@Parameter(hidden = true)
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class CurrentRollingPaperPrincipal
