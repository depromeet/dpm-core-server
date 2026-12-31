# dpm-core-server

## 커밋·PR 작업자

AI 도구를 공동 커밋자(co-author)로 절대 넣지 않는다. 아래 항목 모두 포함:

- `Co-authored-by: Claude ...` / `Co-Authored-By: Claude ...` trailer 금지
- `Co-authored-by: Cursor <cursoragent@cursor.com>` trailer 금지
- `Co-authored-by: Copilot <...>` / `Co-authored-by: GitHub Copilot <...>` trailer 금지
- `Co-authored-by: ChatGPT <...>` 및 기타 AI 도구 trailer 금지
- `Made with Cursor` / `Generated with Claude Code` 등 AI 도구 광고 문구 금지
- 커밋 후 trailer가 붙었다면 즉시 제거하고, push됐으면 `--force-with-lease`로 덮는다 (작업 브랜치에 한함, `main`/`master` force 금지).

---

## 모듈 구조

```
domain → application → persistence / entity
codegen → (jOOQ 클래스 생성, build 의존만)
```

의존 방향은 단방향. `application`이 `persistence` 패키지를 직접 import하면 위반.

## 헥사고날 규칙

- **domain**: 프레임워크 의존 금지. `@Service` / `@Repository` / `@Transactional` 사용 불가.
- **application**: JPA Entity 직접 참조 금지. persistence에 접근할 땐 Port 인터페이스만.
- **Port 네이밍**: outbound → `*PersistencePort` / inbound → `*QueryUseCase`, `*CommandUseCase`
- 상세: `.agents/skills/hexagonal-arch/SKILL.md`

## API 작성 규칙

- 응답은 `CustomResponse<T>` 래핑 필수. 데이터 반환 시 `CustomResponse.ok(data)` / `created(data)`, 본문 없음은 `CustomResponse.noContent()`.
- Controller 구현체 / Api 인터페이스(Swagger) 파일 분리. `*Api.kt` + `*Controller.kt`.
- 인증: `@PreAuthorize("hasAuthority('permission:name')")` + `@CurrentMemberId memberId: MemberId`
- 에러코드 형식: `도메인-HTTP상태코드-순번` (예: `ATTENDANCE-403-01`)
- URL 버전 정책:
  - `/v1/` · `/v2/` · `/v3/` 모두 application 모듈에서 현재 운영 중. 레거시 아님.
  - **버전 올리기 규칙**: DTO·파라미터 변경이 생기면 버전을 올리고(예: `/v1/` → `/v2/`), 기존 버전은 유지한 채 배포. 프론트 작업이 끝나면 기존 버전을 삭제한다.
- 상세: `.agents/skills/api-design/SKILL.md`

## 커밋 · PR

> ⚠️ **자동 커밋·PR 금지**: 코드 작성 완료 후 묻지 않고 커밋·PR을 진행하지 않는다.  
> 항상 아래 트리거 규칙을 따른다.

| 지시어 | 수행 범위 |
|---|---|
| "구현해줘" / "수정해줘" / "고쳐줘" / "적용해줘" | 파일 변경만. 완료 후 "커밋할까요?" 묻는다. |
| "커밋해줘" | 커밋만. 푸시·PR은 별도 지시 필요. |
| "푸시해줘" / "push" | 커밋 + 푸시. PR은 별도 지시 필요. |
| "PR 올려줘" / "PR까지" | 커밋 + 푸시 + PR 생성. |

- 타입: `feat` / `fix` / `refactor` / `docs` / `test` / `chore` / `ci`
- PR 베이스 브랜치: `develop`
- PR 본문 필수 섹션: Summary(Closes #번호) / Tasks / API(변경 시) / ETC
- PR 본문·제목 금지 규칙은 `.claude/skills/pr-body.md` 를 따른다 (분할 메타·이전 PR 참조·Figma ID 금지, 상세 API 섹션 요구사항).
- Assignee: `@me`
- Reviewer: 공동 작업자 `hwistlezz` / `cowboysj` / `5eoyng` 중 **작성자를 제외한 나머지 전원**. GitHub login 기준으로 결정하며, `git config user.name` (사람 이름) 이 아니라 `gh api user --jq .login` 결과를 사용한다.
- 상세: `.agents/skills/git-workflow/SKILL.md`

## 알림

커피챗·모임 등 영역별 알림은 **공통 알림함**을 사용한다. 도메인별 `*PushService` 신설 금지. `AbsenceReasonPushService` 는 결석 사유서 전용 레거시이므로 다른 도메인에서 재사용하지 않는다.

- 알림함만 기록: `InboxNotificationCommandUseCase.record` / `recordAll` — 반드시 호출자의 트랜잭션 안에서 호출. 트랜잭션 롤백 시 알림도 남지 않음.
- 알림함 + OS 푸시: `InboxNotificationPushCommandUseCase.recordWithPush` / `recordAllWithPush` — `validUntil` · `sendAt` 지정. 즉시·예약 발송 같은 경로.
- 영역(`InboxNotificationArea`): `COFFEE_CHAT` / `GATHERING`
- 분류(`InboxNotificationCategory`): `RECEIVED` / `SENT` / `REMINDER`
- 중복 방지 키: `(수신자, 영역, 키)` 유니크. 호출자가 고유 키를 결정 (예: `meetupId:firstJoin`).
- 영역별로 반드시 구현해야 하는 outbound port:
  - `InboxNotificationActionResolver` — 알림 → 원본의 현재 상태·지금 가능한 행동(일괄 조회)
  - `InboxPushSendGuard` — 발송 직전에 원본·수신자 상태 재검사
- `NotificationMessageType` enum 에 템플릿 추가 후 `AbsenceReasonPushService` 로 직접 Expo 호출하는 패턴은 금지. 알림함의 `type` · `title` · `body` · `payload` 로 표현한다.
- 상세: `.claude/skills/notifications.md` · 공통 모듈 레퍼런스 PR: #867 (알림함), #872 (푸시·실패 복구)

## 도메인 핵심 상태값

출석: `PENDING` → `PRESENT` / `LATE` / `ABSENT` / `EXCUSED_ABSENT`
피드백: `AVAILABLE` / `BEFORE_START` / `SUBMITTED` / `EXPIRED` / `ATTENDANCE_INCOMPLETE` / `NOT_TARGET`
결석 사유서는 제출·재제출하면 `PENDING`으로 저장하고 출석은 그대로 둔다. 운영진이 승인하면 출석을 `EXCUSED_ABSENT`로 바꾸고, 반려하면 출석을 유지한다. 승인된 사유서는 디퍼가 수정·삭제할 수 없다.
상세: `.agents/skills/domain-model/SKILL.md`

## 미사용 도메인 (무시)

아래 도메인은 현재 사용하지 않는다. 코드 리뷰·감사·테스트 작성 등 모든 작업에서 고려 대상에서 제외.

- `afterParty` — `application/src/main/kotlin/core/application/afterParty/`
- `bill` — `application/src/main/kotlin/core/application/bill/`
- `gathering` — `application/src/main/kotlin/core/application/gathering/`

## 테스트 패턴

- 단위: Fake 포트 + 실제 서비스 조립 (`AttendanceTestFixture` 패턴). SpringContext 없음.
- 통합: `@Tag("mysql-integration")`, 실제 MySQL.
- 계약: `*ContractTest` — 경로·권한·응답 필드 검증.
- 다기수 시나리오 체크리스트 포함. 상세: `.agents/skills/testing-patterns/SKILL.md`

## 빌드 환경

- Java 21, Gradle, ktlint (전 서브모듈)
- jOOQ + JPA 혼용 (신규 조회 쿼리는 jOOQ 선호)
- QA 계정 필터: `@dpm.test` 도메인 집계·통계 쿼리에서 제외

## 스킬 목록

스킬 파일 위치: **Codex** → `.agents/skills/<이름>/SKILL.md` / **Claude Code** → `.claude/skills/<이름>.md`

| 스킬 | 용도 |
|---|---|
| `hexagonal-arch` | 레이어 경계 규칙 |
| `domain-model` | 도메인 용어·상태값 |
| `api-design` | API 작성 패턴 |
| `git-workflow` | 커밋·PR 규칙 |
| `testing-patterns` | 테스트 작성 규칙 + 다기수 시나리오 |
| `multi-cohort-scenarios` | 다기수 페르소나 5종 |
| `codebase-map` | 패키지·클래스 위치 맵 |
| `dev-commands` | Gradle 빌드·테스트 커맨드 |
| `db-migration` | DB 마이그레이션 규칙 |
| `git-worktree` | Worktree + 포트 충돌 방지 |
| `notifications` | 공통 알림함·푸시 모듈 사용 가이드 (커피챗·모임 공용) |
| `pr-body` | PR 본문·제목 작성 규칙 (금지 패턴 + 상세 API 섹션) |

## 에이전트 목록

| 에이전트 | 역할 | Claude Code | Codex |
|---|---|---|---|
| `feature-planner` | 요구사항 분석·계획 수립 | `.claude/agents/feature-planner.md` | `.codex/agents/feature-planner.toml` |
| `feature-implementer` | 계획 받아 구현 (병렬 하위 에이전트 조율) | `.claude/agents/feature-implementer.md` | `.codex/agents/feature-implementer.toml` |
| `bugfix-investigator` | 버그 원인 특정·수정 계획 | `.claude/agents/bugfix-investigator.md` | `.codex/agents/bugfix-investigator.toml` |
| `springboot-kotlin-reviewer` | 헥사고날·트랜잭션·보안 리뷰 | `.claude/agents/springboot-kotlin-reviewer.md` | `.codex/agents/springboot-kotlin-reviewer.toml` |
| `code-writer` | 단일 Kotlin 파일 작성 (병렬 호출용) | `.claude/agents/code-writer.md` | `.codex/agents/code-writer.toml` |
| `test-writer` | 단위·계약·통합 테스트 작성 (병렬 호출용) | `.claude/agents/test-writer.md` | `.codex/agents/test-writer.toml` |
| `doc-writer` | PR 본문·SQL 헤더·커밋 메시지 작성 (병렬 호출용) | `.claude/agents/doc-writer.md` | `.codex/agents/doc-writer.toml` |

### 병렬 에이전트 패턴

기능 구현 시 application 레이어 작성을 병렬로 진행한다:

```
# code-writer: 도메인별 동시 호출
Agent(code-writer): XxxCommandService 작성
Agent(code-writer): XxxQueryService 작성       ← 동시에
Agent(code-writer): XxxCommandController 작성  ← 동시에

# test-writer + doc-writer 동시 호출
Agent(test-writer): XxxCommandServiceTest 작성
Agent(doc-writer):  PR 본문 초안 작성           ← 동시에
```

## 세션 메모리

매 세션 시작 시 `.agents/memory/project.md` 를 확인해 누적 교정 사항을 파악한다.
교정 사항 추가는 아래 워크플로우 에이전트를 사용한다.

## 행동 규칙 (Codex 훅 등가)

Codex에는 훅이 없으므로 아래 규칙을 항상 직접 실행한다.

| 시점 | 규칙 |
|---|---|
| `AGENTS.md` / `.agents/skills/` 편집 전 | lesson 흐름을 거쳤는지 확인. 아니면 편집 중단 후 lesson 에이전트 실행 |
| `git push` / `gh pr create` 전 | `./gradlew ktlintCheck` 실행. 위반 시 `./gradlew ktlintFormat` 후 재시도 |
| `gh pr create` 전 | `.agents/skills/multi-cohort-scenarios/SKILL.md` 체크리스트 확인 |
| 세션 종료 시 | 교정 사항이 있었다면 lesson 에이전트를 실행해 규칙화 고려 |

## 워크플로우

**Claude Code**: `/lesson` · `/feature` · `/bugfix` 커맨드 사용  
**Codex**: `.codex/agents/lesson.toml` · `.codex/agents/feature.toml` · `.codex/agents/bugfix.toml` 에이전트 사용

| 워크플로우 | 역할 | Claude Code | Codex |
|---|---|---|---|
| `lesson` | 교정 → 규칙화 → 메모리 저장 | `/lesson` | `.codex/agents/lesson.toml` |
| `feature` | 플래닝→구현→리뷰→PR 오케스트레이터 | `/feature` | `.codex/agents/feature.toml` |
| `bugfix` | 원인 파악→수정→리뷰→PR 오케스트레이터 | `/bugfix` | `.codex/agents/bugfix.toml` |
