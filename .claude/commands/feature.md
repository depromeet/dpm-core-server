---
name: feature
description: 요구사항을 받아 검토→구현→리뷰→PR까지 멀티 에이전트로 자동 진행하는 피처 개발 워크플로우.
---

# /feature — 피처 개발 워크플로우

세 에이전트가 순서대로 실행된다:

```
feature-planner     (검토)  → 요구사항 분석, 질문, 계획 수립
feature-implementer (구현)  → 헥사고날 준수, 테스트 작성·실행, DB 마이그레이션
springboot-kotlin-reviewer (리뷰) → 아키텍처·다기수·도메인·보안 검토
```

---

## 실행 흐름

### Phase 1 — feature-planner 실행

`feature-planner` 에이전트를 호출한다.

에이전트가 하는 일:
- Figma URL이 있으면 Figma MCP로 UI 분석 → 요구사항 추출
- 도메인·영향 레이어·다기수 여부·DB 변경 필요 여부 스스로 추론
- 추론 불가한 것만 사용자에게 질문 (worktree 여부, PR 여부 포함)
- 구현 계획 출력 (파일 목록, API 스펙, 테스트 케이스, 다기수 시나리오, DB 변경, worktree: 사용/미사용, 커밋/PR 정책)

사용자가 계획을 승인(`y`)하면 Phase 2로 진행.  
수정 요청이 있으면 계획을 반영한 뒤 재승인.

---

### Phase 2 — feature-implementer 실행

승인된 계획을 `feature-implementer` 에이전트에 전달한다.

에이전트가 하는 일:
- worktree/브랜치 생성 (계획에 따라)
- domain → persistence → application 순으로 구현
- 단위 테스트 (Fake 포트 패턴)
- 계약 테스트 (신규 API)
- 통합 테스트 (복잡한 쿼리, 다기수 시나리오)
- DB 마이그레이션 SQL 작성 (변경 있을 때)

**완료 조건 (반드시 실행):**
```bash
./gradlew :application:test              # 전체 테스트 통과
./gradlew ktlintCheck                     # 포맷 위반 없음

# DB 쿼리/트랜잭션 변경 시 (CI에 포함 안 됨, 수동 실행)
DPM_IT_MYSQL_URL='...' DPM_IT_MYSQL_USERNAME='...' DPM_IT_MYSQL_PASSWORD='...' \
  ./gradlew :application:mysqlIntegrationTest
```

> `mysqlIntegrationTest`는 환경변수 없으면 silently skip되므로 "실행했는지" 를 명시해야 한다.

**API 추가·변경 시 추가 확인:**

신규 컨트롤러·`@ApiResponse` 수정이 있으면 아래를 반드시 실행한다.
```bash
./gradlew :application:test --tests "*.MemberManagementContractControllerTest"
```
실패 시 `.claude/skills/openapi-spec.md` 의 금지 패턴·체크리스트 확인 후 수정.
주요 위반: `Schema(implementation = CustomResponse::class)` → `Schema(ref = "#/components/schemas/CustomResponseVoid")`

완료 후 구현 파일 목록 + 테스트 실행 결과(통과/실패/skip)를 요약해서 출력.

---

### Phase 3 — springboot-kotlin-reviewer 실행

구현 파일 목록을 `springboot-kotlin-reviewer` 에이전트에 전달한다.

에이전트가 검토하는 항목:
- 헥사고날 아키텍처 위반 (레이어 의존 방향, Port 우회)
- 다기수 시나리오 누락 (activeCohortId 필터, 이전 기수 접근 차단)
- 도메인 상태 전이 오류 (PENDING → EXCUSED_ABSENT 직접 전환 등)
- Kotlin 관용구 (`!!`, `var`, sealed class else 분기)
- 트랜잭션·동시성 (전파 범위, 낙관적/비관적 락)
- 보안 (`@PreAuthorize` 누락, SQL Injection)
- 테스트 커버리지 누락

**결과에 따른 분기:**

🔴 BLOCK 이슈 있음
→ feature-implementer에게 이슈 목록 전달해서 재작업
→ 재작업 완료 후 테스트·ktlintCheck 재실행
→ springboot-kotlin-reviewer 재실행

🟡 WARN 이하만 있음
→ WARN 목록을 사용자에게 보여주고 계속 진행 여부 확인
→ 확인 후 Phase 4로 진행

---

### Phase 4 — 커밋 · PR 생성 (명시적 지시 시에만)

- `"커밋해줘"` → 커밋만 (Phase 4-A)
- `"PR 올려줘"` / `"PR까지"` → 커밋 + PR 생성 (Phase 4-A + 4-B)

사용자가 명시하지 않으면 멈추고 어떻게 할지 묻는다.

#### Phase 4-A — 커밋

```bash
git add <구현 파일들>
git commit -m "<type>: <설명>"
```

#### Phase 4-B — 푸시 + PR 생성

**reviewer 결정:**

공동 작업자 풀 — `hwistlezz`, `cowboysj`, `5eoyng`. 작성자 제외하고 **나머지 전원** 을 reviewer 로 지정한다. GitHub login 기준(사람 이름이 아닌 로그인 ID).

```bash
# 작성자 GitHub login 에 따라 reviewer 플래그 자동 계산.
# git config user.name 은 "Sujin Kim" 같은 사람 이름이라 reviewer 매칭에 못 쓴다.
AUTHOR=$(gh api user --jq .login 2>/dev/null)
REVIEWER_FLAGS=""
for login in hwistlezz cowboysj 5eoyng; do
  [ "$AUTHOR" != "$login" ] && REVIEWER_FLAGS="$REVIEWER_FLAGS --reviewer $login"
done

git push -u origin HEAD

gh pr create \
  --base develop \
  --assignee "@me" \
  $REVIEWER_FLAGS \
  --label "<커밋 타입에 맞는 label>" \
  --title "<type>: <설명>" \
  --body "..."
```

PR 본문 작성:
- 필수 섹션: Summary / Tasks / API (변경 시) / ETC
- 금지 패턴·상세 API 섹션 요구사항은 `.claude/skills/pr-body.md` 를 따른다. 특히 분할 메타("(1/3)", "stacked PR 중 N/3", "#XXX 를 닫고 쪼개 올렸습니다") · 이전 PR 참조로 시작하는 Summary · Figma 식별자(F3-01 등) 금지.
- Summary 에 **테스트 실행 결과** 반드시 포함 (어떤 테스트를 돌렸고 통과/실패/skip 몇 건인지).
- 공통 포맷 레퍼런스: `.claude/skills/git-workflow.md` · `.claude/skills/pr-body.md`

---

## 참조 스킬

| 단계 | 참조 |
|---|---|
| 아키텍처 판단 | `.claude/skills/hexagonal-arch.md` |
| 도메인 상태값 | `.claude/skills/domain-model.md` |
| API 작성 | `.claude/skills/api-design.md` |
| 다기수 시나리오 | `.claude/skills/multi-cohort-scenarios.md` |
| 테스트 패턴 | `.claude/skills/testing-patterns.md` |
| DB 마이그레이션 | `.claude/skills/db-migration.md` |
| Worktree | `.claude/skills/git-worktree.md` |
| 커밋·PR | `.claude/skills/git-workflow.md` |
| OpenAPI 스펙 | `.claude/skills/openapi-spec.md` |
