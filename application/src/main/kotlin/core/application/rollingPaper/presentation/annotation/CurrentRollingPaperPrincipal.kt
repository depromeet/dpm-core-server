package core.application.rollingPaper.presentation.annotation

/**
 * 롤링페이퍼 API 에서 현재 요청자를 받는 파라미터용 어노테이션.
 *
 * 회원 토큰이면 [core.domain.rollingPaper.vo.RollingPaperPrincipal.Member], 외부인 토큰이면
 * [core.domain.rollingPaper.vo.RollingPaperPrincipal.External] 로 해석된다.
 * 인증되지 않았거나 알 수 없는 subject_type 이면 401.
 *
 * 회원 전용 API 는 기존 `@CurrentMemberId` 를 쓰고, 외부인도 통과시켜야 하는 롤페 API 에서만 쓴다.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class CurrentRollingPaperPrincipal
