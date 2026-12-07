# #789 롤링페이퍼 외부인 로그인 — 남은 작업

**브랜치:** `feat/rolling-paper/789-external-login` → `develop` 머지 완료  
**DB 마이그레이션:** `2612072130_refresh_tokens_external_member.sql` dev 적용 완료

---

## 완료된 작업

| Phase | 내용 |
|---|---|
| 1 | 기존 로그인·JWT 코드 파악 |
| 2 | DB 마이그레이션 (refresh_tokens 외부인 컬럼) |
| 3 | JWT `subject_type` claim 추가 |
| 4 | `@CurrentMemberId` 외부인 차단 |
| 5 | 진입점 쿠키 (`OAUTH2_CLIENT`) |
| 6 | `RollingPaperLoginService` 신규 |
| 7 | `CustomAuthenticationSuccessHandler` 분기 |
| 8 | `RollingPaperMemberResolver` 외부인 지원 |
| 9 | `GET /v1/rolling-papers/me` 외부인 분기 |
| 12 | Reissue · Logout 외부인 지원 |

---

## 남은 작업

### Phase 10 — 외부인 접근 가능 API 확장

현재 아래 엔드포인트들이 `@CurrentMemberId`를 써서 외부인 토큰을 받으면 `JWT-403-1`을 돌려준다.  
외부인이 쓸 수 있어야 하는 API를 `@CurrentRollingPaperPrincipal`로 전환하고 서비스 오버로드를 추가한다.

| 엔드포인트 | 현재 | 변경 필요 |
|---|---|---|
| `POST /v1/rolling-papers/invites/{slug}/rolling-papers` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `POST /v1/rolling-papers/{rollingPaperId}/replies` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `POST /v1/rolling-papers/me/invite` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `PATCH /v1/rolling-papers/{rollingPaperId}/read` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `POST /v1/rolling-papers/{rollingPaperId}/reports` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `GET /v1/rolling-papers/me/received` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `GET /v1/rolling-papers/me/sent` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |
| `GET /v1/rolling-papers/invites/{slug}/rolling-papers` | `@CurrentMemberId` | `@CurrentRollingPaperPrincipal` |

> `POST /v1/members/{memberId}/rolling-papers`, `GET /v1/rolling-papers/recipients`, `GET /v1/members/{memberId}/rolling-papers` — `hasAuthority('read:member')` 필요, 외부인 대상 아님. 그대로 유지.

**작업 내용:**
1. 컨트롤러: `@CurrentMemberId memberId: MemberId` → `@CurrentRollingPaperPrincipal principal: RollingPaperPrincipal`
2. 서비스: `RollingPaperCommandService`, `RollingPaperQueryService`에 `RollingPaperPrincipal`을 받는 오버로드 추가
3. `RollingPaperInviteService.createMyInvite(principal)` 오버로드

---

### Phase 11 — 외부인 탈퇴 API

```
DELETE /v1/rolling-papers/me
```

- 헤더: `Authorization: Bearer <external_refresh_token>`
- 동작: `external_members.deleted_at` 세팅 + 해당 외부인 refresh_token 전부 삭제
- 에러: `ROLLING-PAPER-404-01 EXTERNAL_MEMBER_NOT_FOUND`
- `@PreAuthorize("isAuthenticated()")` + `@CurrentRollingPaperPrincipal` 사용
- 외부인 토큰이 아닌 경우(`RollingPaperPrincipal.Member`) → `403` 또는 무시 (정책 결정 필요)

**필요한 파일:**
- `RollingPaperCommandController` — DELETE 엔드포인트 추가
- `RollingPaperCommandApi` — Swagger 추가
- `RollingPaperCommandService` — `withdrawExternalMember(ExternalMemberId)` 추가
- `ExternalMemberPersistencePort` — `softDelete(ExternalMemberId)` 추가
- `ExternalMemberRepository` / `ExternalMemberJpaRepository` — 삭제 쿼리

---

### Phase 13 — 테스트

| 테스트 | 종류 | 미작성 대상 |
|---|---|---|
| `RollingPaperLoginServiceTest` | 단위 | 외부인 신규 생성 / 기존 조회 / 토큰 발급 |
| `RollingPaperSessionServiceTest` | 단위 | 외부인 토큰 재발급 / 로그아웃 |
| `OAuthCallbackRedirectServiceTest` | 단위 | `rememberClient` / `readClient` / 쿠키 없을 때 |
| `JwtAuthenticationFilterTest` | 단위 | 외부인 토큰 → `ExternalMember` 인증 경로 (추가) |
| `CurrentRollingPaperPrincipalArgumentResolverTest` | 단위 | Member · External 분기 / 미인증 |
| `RollingPaperContractControllerTest` | 계약 | Phase 10 추가 엔드포인트 외부인 경로 |
| `RollingPaperExternalLoginMySqlIntegrationTest` | 통합 | 로그인→조회→재발급→로그아웃 E2E (MySQL) |

---

## Dev 테스트 체크리스트

> **준비 완료** — DB 마이그레이션 적용, dev 서버 최신 빌드 배포 후 아래 순서로 테스트.

```
[ ] 1. GET /v1/rolling-papers/event           → 200, 로그인 없이 이벤트 기간 확인
[ ] 2. GET /login/kakao?client=rolling-paper  → 카카오 로그인 시작, OAUTH2_CLIENT 쿠키 세팅 확인
[ ] 3. 카카오 OAuth 완료                      → rolling-paper URL로 리다이렉트 + refresh_token 쿠키
[ ] 4. POST /v1/reissue                       → 외부인 access_token 발급 확인
[ ] 5. GET /v1/rolling-papers/me              → 200, external_member 기준 롤링페이퍼 조회
[ ] 6. POST /v1/reissue (만료 직전 토큰)     → 토큰 재발급 (회전)
[ ] 7. POST /logout                           → 외부인 refresh_token 삭제 확인
[ ] 8. 같은 이메일 재로그인                   → 기존 external_member 재사용 확인
```

---

## 파일 위치 참고

| 파일 | 경로 |
|---|---|
| DB 마이그레이션 | `db/pending/2612072130_refresh_tokens_external_member.sql` |
| JWT 필터 | `application/.../security/oauth/token/JwtAuthenticationFilter.kt` |
| 로그인 서비스 | `application/.../rollingPaper/application/service/RollingPaperLoginService.kt` |
| 세션 서비스 | `application/.../rollingPaper/application/service/RollingPaperSessionService.kt` |
| Principal resolver | `application/.../rollingPaper/presentation/resolver/CurrentRollingPaperPrincipalArgumentResolver.kt` |
| Redirect 서비스 | `application/.../security/oauth/redirect/OAuthCallbackRedirectService.kt` |
