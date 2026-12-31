# 공통 알림함·푸시 모듈 사용 가이드

커피챗·모임 등 **영역별 알림은 공통 알림함을 사용한다**. 도메인별 `*PushService` 를 새로 만들지 않는다.

레퍼런스 PR — #867 (알림함), #872 (푸시·기기별 발송 결과·실패 복구).

## 원칙

- 알림의 유일한 저장소는 `inbox_notifications`. 수신자별 한 행, `(수신자, 영역, 중복 방지 키)` 유니크.
- 기록은 **호출자의 트랜잭션 안에서만** 동작. 원본 변경이 롤백되면 알림도 남지 않는다. 트랜잭션 없이 부르면 실패.
- OS 푸시가 필요하면 알림함 기록과 **같은 트랜잭션** 안에서 요청. 커밋 후 즉시 1회 시도, 실패 시 복구 스케줄러가 처리.
- `AbsenceReasonPushService` / `NotificationMessageType` enum 에 템플릿을 추가해 Expo 로 직접 발송하던 **레거시 경로는 신규 도메인에서 쓰지 않는다**.

## 어떤 API 를 쓸지

| 상황 | 사용할 UseCase | 비고 |
|---|---|---|
| 알림함에만 남김 (앱 아이콘 뱃지만, 푸시 X) | `InboxNotificationCommandUseCase.record` / `recordAll` | 수신자 1명 / N명 |
| 알림함 + OS 푸시 (즉시) | `InboxNotificationPushCommandUseCase.recordWithPush` / `recordAllWithPush` | `InboxPushOptions.sendAt = null` |
| 알림함 + OS 푸시 (예약) | 위와 동일 | `InboxPushOptions.sendAt = <시각>` |

둘 다 호출자의 `@Transactional` 안에서 호출. 트랜잭션 전파 없이는 작동하지 않는다.

## 필수 입력값

- **수신자**: `MemberId`. 중간에 영구 삭제된 회원은 공유 잠금으로 걸러진다.
- **영역**(`InboxNotificationArea`): `COFFEE_CHAT` / `GATHERING`
- **유형**(`InboxNotificationType`): 영역별로 확장 — 예: `GATHERING_FIRST_JOIN`, `GATHERING_SCHEDULE_CHANGED`, `COFFEE_CHAT_REQUEST_RECEIVED`
- **분류**(`InboxNotificationCategory`): `RECEIVED` / `SENT` / `REMINDER`
- **원본**(`InboxNotificationTarget`): `targetType` + `targetId` — 알림이 가리키는 비즈니스 객체 (예: `GATHERING` + `meetupId`)
- **중복 방지 키**: 호출자가 결정하는 고유 키. 예: `"meetup:${meetupId}:firstJoin"`
- **제목·본문**: 서버에서 완성된 문자열
- **payload**: `Map<String, String>` — 짧은 식별자·표시 값만. URL 형태는 거절됨.

## 영역별로 반드시 구현해야 하는 outbound port

영역을 신설하면 아래 두 구현체를 등록해야 알림함·푸시가 올바르게 동작한다.

### 1. `InboxNotificationActionResolver`

알림 목록 조회(`GET /v1/notifications/inbox`) 응답에 **"현재 상태"** 와 **"지금 가능한 행동"** 을 채운다.

```kotlin
@Component
class GatheringInboxActionResolver(
    private val meetupQueryPort: MeetupPersistencePort,
) : InboxNotificationActionResolver {
    override fun supports(area: InboxNotificationArea) = area == InboxNotificationArea.GATHERING

    override fun resolve(targets: List<InboxNotificationTarget>): Map<InboxNotificationTarget, InboxNotificationTargetState> {
        // 페이지당 한 번의 일괄 조회로 상태 + availableActions 를 채운다.
    }
}
```

- 반드시 **일괄 조회**로 N+1 피하기.
- 구현이 없는 영역은 `availableActions = []` · `targetStatus = null` 로 비어 반환.

### 2. `InboxPushSendGuard`

푸시 발송 **직전에** 재검사. 알림함 기록 시점과 발송 시점 사이에 상태가 바뀌었을 수 있다.

```kotlin
@Component
class GatheringInboxPushSendGuard(
    private val meetupQueryPort: MeetupPersistencePort,
) : InboxPushSendGuard {
    override fun supports(area: InboxNotificationArea) = area == InboxNotificationArea.GATHERING

    override fun check(target: InboxNotificationTarget, recipient: MemberId): InboxPushSendDecision {
        // 예: 모임이 취소됐으면 SKIP, 수신자가 더 이상 참여자가 아니면 SKIP.
    }
}
```

- 차단하면 그 알림의 푸시 작업은 조용히 취소된다 (알림함에는 이미 남아 있음).

## 전형적 호출 패턴

```kotlin
@Transactional
fun confirmJoin(meetupId: MeetupId, memberId: MemberId) {
    val meetup = meetupPort.findByIdForUpdate(meetupId) ?: throw MeetupNotFoundException()
    meetup.addParticipant(memberId)
    meetupPort.save(meetup)

    // 첫 참여일 때만 호스트에게 알림 + 푸시
    if (meetup.firstJoin()) {
        inboxPush.recordWithPush(
            InboxNotificationDraft(
                recipientId = meetup.hostMemberId,
                area = InboxNotificationArea.GATHERING,
                type = InboxNotificationType.GATHERING_FIRST_JOIN,
                category = InboxNotificationCategory.RECEIVED,
                target = InboxNotificationTarget(GATHERING, meetupId.value),
                dedupKey = "meetup:${meetupId.value}:firstJoin",
                title = "모임에 첫 참여자가 생겼어요!",
                body = "'${meetup.title}' 에 ${joinerName}님이 함께해요.",
                payload = mapOf("meetupId" to meetupId.value.toString()),
            ),
            options = InboxPushOptions.immediate(validFor = Duration.ofHours(6)),
        )
    }
}
```

## 하지 말 것

- `NotificationMessageType` enum 에 `MEETUP_XXX` 템플릿 추가 ❌ — 신규 영역은 알림함의 `type` · `title` · `body` 로 표현
- 도메인에서 `AbsenceReasonPushService.send(...)` 직접 호출 ❌ — 공통 모듈 경유
- `ApplicationEventPublisher.publishEvent` 로 자체 이벤트 설계 후 커스텀 Listener 작성 ❌ — 알림함 record API 가 이미 그 역할
- 중복 방지 플래그(`first_join_notified_at` 같은 컬럼)로 중복 발송 방지 ❌ — `(수신자, 영역, dedupKey)` UNIQUE 로 해결됨
- 트랜잭션 밖에서 `record` 호출 ❌ — 즉시 실패

## 테스트

- 단위: `FakeInboxNotificationPersistencePort` 로 서비스 단위 검증
- 통합: `@Tag("mysql-integration")` + `InboxNotificationMySqlIntegrationTest` 패턴. 중복 사건, 원본 롤백, 수신자 영구 삭제 경합을 반드시 커버.
- `InboxNotificationActionResolver` 는 `supports(area)` 분기 + 일괄 조회 호출 횟수 검증.
- `InboxPushSendGuard` 는 발송 직전 상태 변경 시나리오 검증.
