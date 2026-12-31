-- =============================================================================
-- 2026-12-29 · inbox_push_deliveries, inbox_push_delivery_devices 테이블 생성 (#853)
-- =============================================================================
-- 목적: 알림함 알림의 OS 푸시 발송 작업과 기기별 발송 결과를 저장한다.
--       inbox_push_deliveries        : 발송 작업. 알림 행 한 건당 한 건.
--       inbox_push_delivery_devices  : 기기별 발송. (발송 작업, 푸시 토큰)당 한 건. 티켓과 영수증 결과를 구분해 남긴다.
-- 선행: 2612291000_create_inbox_notifications.sql (#852) 적용 후. 외래키가 inbox_notifications 를 참조한다.
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
--
-- 상태 값
--   inbox_push_deliveries.status
--     PENDING     발송 대기. next_attempt_at 이 지나면 처리한다(예약 발송 시각, 재시도 시각 포함)
--     PROCESSING  실행자 하나가 선점해 처리 중. 이때 next_attempt_at 은 선점 만료 시각이다(요청 묶음을 준비할 때마다 다시 잡는다)
--     COMPLETED   전송 단계 종료. 기기별 결과는 inbox_push_delivery_devices 를 본다
--     EXPIRED     유효 시간(valid_until)이 지나 더 보내지 않고 종료
--     CANCELLED   발송 직전 재검사에서 수신자가 탈퇴·삭제됐거나 원본이 더는 유효하지 않아 종료
--   inbox_push_delivery_devices.status
--     SENDING            요청 직전. 이 상태로 남은 행은 응답을 기록하지 못한 것이다
--     RETRY_WAITING      공급자가 받지 않았다(연결 실패, 429, 5xx, 속도 제한 티켓). 다음 시도에서 다시 보낸다
--     UNCERTAIN          요청은 나갔을 수 있는데 응답을 받지 못했거나, 받은 티켓을 쓸 수 없다(티켓 ID 가 없거나 한 응답에서
--                        겹치거나 100자를 넘음, 알 수 없는 상태 값). 자동으로 다시 보내지 않는다
--     TICKETED           공급자 접수(티켓 ok). 영수증 확인 대기
--     PROVIDER_ACCEPTED  영수증 ok. FCM/APNs 가 받았다(단말 수신 보장은 아님)
--     PROVIDER_REJECTED  영수증 error
--     RECEIPT_MISSING    영수증을 보관 기간 안에 확인하지 못했다
--     TOKEN_INVALID      등록되지 않은 기기(DeviceNotRegistered). 보낼 때의 토큰 등록이 그대로면 그 등록만 지운다
--     REJECTED           공급자가 요청이나 메시지를 거부했다. 다시 보내도 결과가 같다
--     GAVE_UP            작업의 시도 횟수나 이 기기의 요청 횟수를 다 썼다
--     EXPIRED            유효 시간이 지나 보내지 않았다
--     CANCELLED          발송 전에 토큰이 지워졌거나 수신자가 탈퇴·삭제됐거나 원본이 더는 유효하지 않았다
--
-- 인덱스·제약
--   uk_inbox_push_deliveries_notification (inbox_notification_id)
--     알림 행 한 건에 발송 작업을 하나만 둔다. 작업은 INSERT ... SELECT ... ON DUPLICATE KEY UPDATE 로 만들기 때문에
--     이 제약이 없으면 같은 사건을 다시 기록할 때 작업이 늘어난다.
--   idx_inbox_push_deliveries_status_next_attempt (status, next_attempt_at)
--     복구 주기가 처리할 작업(PENDING·PROCESSING 이면서 next_attempt_at 이 지난 행)을 찾는다.
--   uk_inbox_push_delivery_devices_delivery_token (inbox_push_delivery_id, device_token_hash)
--     한 작업에서 같은 기기를 한 행으로만 둔다. 접수된 기기를 다시 보내지 않는 근거다.
--   idx_inbox_push_delivery_devices_status_receipt (status, receipt_check_after)
--     영수증을 확인할 행(TICKETED 이면서 receipt_check_after 가 지난 행)을 찾는다.
--   외래키(ON DELETE CASCADE)
--     inbox_push_deliveries.inbox_notification_id → inbox_notifications.inbox_notification_id
--     inbox_push_delivery_devices.inbox_push_delivery_id → inbox_push_deliveries.inbox_push_delivery_id
--     회원을 영구 삭제하면 그 회원의 알림 행이 지워지고, 발송 작업과 기기별 행이 함께 지워진다(별도 삭제 코드 없음).
--     처리 중이던 실행자가 삭제 뒤에 결과를 쓰려고 해도 부모 행이 없어 남지 않는다.
--
-- device_token_hash 는 푸시 토큰 원문의 SHA-256(16진수 64자)이다. 토큰 원문은 notification_tokens 에만 둔다.
-- notification_token_id 는 요청을 보낼 때 쓴 토큰 등록 행(notification_tokens.notification_token_id)이다.
--   나중에 온 무효 응답(DeviceNotRegistered)으로 토큰을 지울 때 이 값과 현재 등록 행이 같은지 확인한다. 그사이 같은 토큰을
--   지웠다가 다시 등록했다면 행 ID 가 달라 새 등록을 지우지 않는다. 등록 행이 먼저 지워져도 값을 남겨야 해서 외래키는 두지 않는다.
-- 컬럼 타입·이름은 InboxPushDeliveryEntity, InboxPushDeliveryDeviceEntity 와 정확히 일치한다.
-- =============================================================================

-- [1] 발송 작업
START TRANSACTION;

CREATE TABLE IF NOT EXISTS inbox_push_deliveries (
    inbox_push_delivery_id BIGINT      NOT NULL AUTO_INCREMENT,
    inbox_notification_id  BIGINT      NOT NULL,
    status                 VARCHAR(20) NOT NULL,
    valid_until            DATETIME(6) NOT NULL,
    next_attempt_at        DATETIME(6) NOT NULL,
    attempt_count          INT         NOT NULL,
    claim_token            VARCHAR(36) NULL,
    created_at             DATETIME(6) NOT NULL,
    updated_at             DATETIME(6) NOT NULL,
    PRIMARY KEY (inbox_push_delivery_id),
    CONSTRAINT uk_inbox_push_deliveries_notification UNIQUE (inbox_notification_id),
    INDEX idx_inbox_push_deliveries_status_next_attempt (status, next_attempt_at),
    CONSTRAINT fk_inbox_push_deliveries_notification
        FOREIGN KEY (inbox_notification_id) REFERENCES inbox_notifications (inbox_notification_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- [2] 기기별 발송
START TRANSACTION;

CREATE TABLE IF NOT EXISTS inbox_push_delivery_devices (
    inbox_push_delivery_device_id BIGINT       NOT NULL AUTO_INCREMENT,
    inbox_push_delivery_id        BIGINT       NOT NULL,
    device_token_hash             VARCHAR(64)  NOT NULL,
    notification_token_id         BIGINT       NOT NULL,
    status                        VARCHAR(30)  NOT NULL,
    attempt_count                 INT          NOT NULL,
    ticket_id                     VARCHAR(100) NULL,
    error_code                    VARCHAR(50)  NULL,
    ticketed_at                   DATETIME(6)  NULL,
    receipt_check_after           DATETIME(6)  NULL,
    receipt_attempt_count         INT          NOT NULL,
    created_at                    DATETIME(6)  NOT NULL,
    updated_at                    DATETIME(6)  NOT NULL,
    PRIMARY KEY (inbox_push_delivery_device_id),
    CONSTRAINT uk_inbox_push_delivery_devices_delivery_token UNIQUE (inbox_push_delivery_id, device_token_hash),
    INDEX idx_inbox_push_delivery_devices_status_receipt (status, receipt_check_after),
    CONSTRAINT fk_inbox_push_delivery_devices_delivery
        FOREIGN KEY (inbox_push_delivery_id) REFERENCES inbox_push_deliveries (inbox_push_delivery_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('inbox_push_deliveries', 'inbox_push_delivery_devices')
ORDER BY TABLE_NAME;

-- 기대값(2행): inbox_push_deliveries / inbox_push_delivery_devices

SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('inbox_push_deliveries', 'inbox_push_delivery_devices')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 기대값(22행):
--   inbox_push_deliveries(9): inbox_push_delivery_id bigint NO / inbox_notification_id bigint NO / status varchar(20) NO
--     valid_until datetime(6) NO / next_attempt_at datetime(6) NO / attempt_count int NO / claim_token varchar(36) YES
--     created_at datetime(6) NO / updated_at datetime(6) NO
--   inbox_push_delivery_devices(13): inbox_push_delivery_device_id bigint NO / inbox_push_delivery_id bigint NO
--     device_token_hash varchar(64) NO / notification_token_id bigint NO / status varchar(30) NO / attempt_count int NO
--     ticket_id varchar(100) YES / error_code varchar(50) YES / ticketed_at datetime(6) YES
--     receipt_check_after datetime(6) YES / receipt_attempt_count int NO / created_at datetime(6) NO
--     updated_at datetime(6) NO

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('inbox_push_deliveries', 'inbox_push_delivery_devices')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값(6행):
--   inbox_push_deliveries        PRIMARY                                         0  inbox_push_delivery_id
--   inbox_push_deliveries        idx_inbox_push_deliveries_status_next_attempt   1  status,next_attempt_at
--   inbox_push_deliveries        uk_inbox_push_deliveries_notification           0  inbox_notification_id
--   inbox_push_delivery_devices  PRIMARY                                         0  inbox_push_delivery_device_id
--   inbox_push_delivery_devices  idx_inbox_push_delivery_devices_status_receipt  1  status,receipt_check_after
--   inbox_push_delivery_devices  uk_inbox_push_delivery_devices_delivery_token   0  inbox_push_delivery_id,device_token_hash

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('inbox_push_deliveries', 'inbox_push_delivery_devices')
ORDER BY rc.TABLE_NAME;

-- 기대값(2행):
--   inbox_push_deliveries        fk_inbox_push_deliveries_notification    inbox_notification_id
--                                inbox_notifications          inbox_notification_id   CASCADE
--   inbox_push_delivery_devices  fk_inbox_push_delivery_devices_delivery  inbox_push_delivery_id
--                                inbox_push_deliveries        inbox_push_delivery_id  CASCADE

-- 롤백이 필요하면(앱을 이전 버전으로 되돌린 뒤, 자식 테이블부터):
--   DROP TABLE IF EXISTS inbox_push_delivery_devices;
--   DROP TABLE IF EXISTS inbox_push_deliveries;
