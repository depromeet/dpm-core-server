-- =============================================================================
-- 2026-12-29 · 커피챗 신청의 안내·리마인드 처리 기록 테이블과 주기 작업용 인덱스 추가 (#860)
-- =============================================================================
-- 목적: 응답 기한이 지난 신청의 만료 전환, 24시간 무응답 안내, 직접 콕 찌르기, 48시간 자동 응답 리마인드,
--       확정된 약속의 전날·당일 리마인드를 주기 작업이 한 번씩만 처리하도록
--       처리 기록 테이블(coffee_chat_request_reminders) 하나와 coffee_chat_requests 인덱스 2개를 더한다.
--       coffee_chat_requests 의 컬럼은 바꾸지 않는다.
-- 선행: 2612291500_create_coffee_chat_requests.sql, 2612291600_coffee_chat_request_responses.sql 이후
--       (그 파일들이 만든 coffee_chat_requests 와 confirmed_start_at 컬럼을 쓴다)
-- 후행: 없음. 기존 행을 보정하지 않는다.
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatRequestReminderEntity 와 정확히 일치한다.
--       새 테이블과 인덱스 추가뿐이라 이 스크립트만 먼저 적용해도 이전 버전 애플리케이션이 그대로 동작한다.
--       [처리 기록] (신청, 회차, 종류)마다 한 행이다. 행이 있으면 그 회차의 그 안내·리마인드는 이미 처리한 것이다.
--         kind 값: NO_RESPONSE_NOTICE(24시간 무응답 안내), NUDGE(직접 콕 찌르기),
--                  RESPONSE_REMINDER(48시간 자동 응답 리마인드), MEETING_EVE(약속 전날 20시 KST), MEETING_DAY(약속 2시간 전).
--                  값이 늘어날 수 있어 CHECK 로 묶지 않는다.
--         processed_at 은 처리한 시각이다. NUDGE 행의 processed_at 은 찌른 시각이며, 그 뒤 24시간 동안
--         같은 회차의 자동 응답 리마인드를 보내지 않는 기준이다.
--         대상은 신청 행의 값(상태, 신청 시각, 응답 기한, 확정 일시)으로 그때그때 찾고, 이 테이블에는 처리한 사실만 남긴다.
--         미리 만들어 두는 예약 행이 없으므로 이 스크립트를 적용하기 전에 만들어진 신청도 그대로 대상이 된다.
--       [만료] 만료는 이 테이블에 기록하지 않는다. coffee_chat_requests.status 가 EXPIRED 로 바뀐 것이 곧 처리 기록이다.
--         주기 작업은 만료로 바꿀 때 status_changed_at 을 작업이 실행된 시각이 아니라 response_due_at 값으로 남긴다.
--         만료 뒤 재신청 제한은 지금처럼 response_due_at 부터 센다.
--       [회차] round_no 는 그 안내가 속한 일정 제안 회차다. 지금은 모든 신청이 1회차뿐이라 항상 1 이다.
--         다른 시간 제안(후속 작업)으로 회차가 늘면 이전 회차의 기록은 그대로 두고 새 회차에서 다시 센다.
--       [외래키] coffee_chat_request_id → coffee_chat_requests.coffee_chat_request_id, ON DELETE CASCADE 아님(RESTRICT).
--         회원을 영구 삭제할 때 애플리케이션이 그 회원의 신청에 딸린 처리 기록 → 회차 → 신청 순서로 먼저 지운다.
--       [시각] DATETIME(6) 은 다른 테이블과 같이 UTC 기준이다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       테이블·인덱스가 이미 있으면 건너뛰므로 다시 실행해도 된다. 기존 구조를 보정하지는 않으므로 VERIFY 를 확인한다.
--
-- 인덱스
--   uk_coffee_chat_request_reminders_request_round_kind (coffee_chat_request_id, round_no, kind)
--     같은 신청·회차·종류의 처리 기록을 한 건으로 묶는다. 대상 조회에서 "아직 처리하지 않은 신청"을 가려내는 데도 쓴다.
--     coffee_chat_request_id 외래키의 인덱스이기도 하다.
--   idx_coffee_chat_requests_status_response_due (status, response_due_at)
--     주기 작업(기본 5분)이 대기 신청 가운데 응답 기한이 지난 것(만료 전환)과 기한이 남은 것(무응답 안내, 응답 리마인드)을
--     읽는다. 기존 인덱스는 모두 회원 ID 로 시작해서 이 조회에 쓸 수 없고, 인덱스가 없으면 주기마다 테이블 전체를 읽는다.
--   idx_coffee_chat_requests_status_confirmed_start (status, confirmed_start_at)
--     주기 작업이 확정 신청 가운데 약속 시작이 지금부터 28시간 안인 것(전날·당일 리마인드)을 읽는다.
--     확정된 신청은 계속 쌓이므로 상태만으로는 걸러지는 양이 줄지 않아 확정 일시까지 인덱스에 둔다.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_request_reminders 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_request_reminders (
    coffee_chat_request_reminder_id BIGINT      NOT NULL AUTO_INCREMENT,
    coffee_chat_request_id          BIGINT      NOT NULL COMMENT 'coffee_chat_requests.coffee_chat_request_id',
    round_no                        INT         NOT NULL COMMENT '이 안내가 속한 일정 제안 회차. 최초 신청이 1',
    kind                            VARCHAR(30) NOT NULL COMMENT 'NO_RESPONSE_NOTICE, NUDGE, RESPONSE_REMINDER, MEETING_EVE, MEETING_DAY',
    processed_at                    DATETIME(6) NOT NULL COMMENT '처리한 시각. NUDGE 는 찌른 시각',
    PRIMARY KEY (coffee_chat_request_reminder_id),
    CONSTRAINT uk_coffee_chat_request_reminders_request_round_kind UNIQUE (coffee_chat_request_id, round_no, kind),
    CONSTRAINT fk_coffee_chat_request_reminders_request
        FOREIGN KEY (coffee_chat_request_id) REFERENCES coffee_chat_requests (coffee_chat_request_id),
    CONSTRAINT chk_coffee_chat_request_reminders_round_no CHECK (round_no >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 신청의 안내·리마인드 처리 기록 (신청·회차·종류마다 한 행)';

COMMIT;

-- [2] idx_coffee_chat_requests_status_response_due (status, response_due_at)
START TRANSACTION;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND INDEX_NAME   = 'idx_coffee_chat_requests_status_response_due'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_coffee_chat_requests_status_response_due ON coffee_chat_requests (status, response_due_at)',
    'SELECT ''idx_coffee_chat_requests_status_response_due already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [3] idx_coffee_chat_requests_status_confirmed_start (status, confirmed_start_at)
START TRANSACTION;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND INDEX_NAME   = 'idx_coffee_chat_requests_status_confirmed_start'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_coffee_chat_requests_status_confirmed_start ON coffee_chat_requests (status, confirmed_start_at)',
    'SELECT ''idx_coffee_chat_requests_status_confirmed_start already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'coffee_chat_request_reminders'
ORDER BY ORDINAL_POSITION;

-- 기대값: 5행, 모두 NO
--   coffee_chat_request_reminder_id bigint / coffee_chat_request_id bigint / round_no int /
--   kind varchar(30) / processed_at datetime(6)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND (
      TABLE_NAME = 'coffee_chat_request_reminders'
      OR (TABLE_NAME = 'coffee_chat_requests' AND INDEX_NAME IN (
          'idx_coffee_chat_requests_status_response_due',
          'idx_coffee_chat_requests_status_confirmed_start'
      ))
  )
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: 4행
--   coffee_chat_request_reminders / PRIMARY : coffee_chat_request_reminder_id (NON_UNIQUE=0)
--   coffee_chat_request_reminders / uk_coffee_chat_request_reminders_request_round_kind :
--       coffee_chat_request_id,round_no,kind (NON_UNIQUE=0)
--   coffee_chat_requests / idx_coffee_chat_requests_status_confirmed_start : status,confirmed_start_at (NON_UNIQUE=1)
--   coffee_chat_requests / idx_coffee_chat_requests_status_response_due    : status,response_due_at (NON_UNIQUE=1)

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME = 'coffee_chat_request_reminders';

-- 기대값: 1행, DELETE_RULE 은 CASCADE 가 아니다(NO ACTION 또는 RESTRICT)
--   fk_coffee_chat_request_reminders_request / coffee_chat_request_id → coffee_chat_requests.coffee_chat_request_id

SELECT tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME        = 'coffee_chat_request_reminders'
  AND tc.CONSTRAINT_TYPE   = 'CHECK';

-- 기대값: 1행, ENFORCED 는 YES
--   chk_coffee_chat_request_reminders_round_no : round_no >= 1

SELECT COUNT(*) AS reminder_without_request
FROM coffee_chat_request_reminders m
WHERE NOT EXISTS (
    SELECT 1 FROM coffee_chat_requests r WHERE r.coffee_chat_request_id = m.coffee_chat_request_id
);

-- 기대값: 0

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 애플리케이션을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 스키마를 그대로 두고 애플리케이션만 이전 버전으로 되돌려도 된다. 이전 버전은 새 테이블과 인덱스를 쓰지 않는다.
-- 다만 이전 버전의 회원 영구 삭제는 처리 기록을 지우지 않아, 처리 기록이 남은 신청의 당사자를 영구 삭제하려 하면
-- 외래키에 막혀 실패한다. 이전 버전에서 영구 삭제를 써야 하면 아래 DROP TABLE 을 먼저 실행한다.
-- 주기 작업이 이미 EXPIRED 로 바꾼 신청은 되돌리지 않는다. 이전 버전도 EXPIRED 를 읽는다.
-- 테이블을 지우면 처리 기록이 사라진다. 다시 배포하면 조건에 맞는 신청이 한 번 더 대상이 되지만
-- 알림함의 중복 방지 키가 같아 알림과 푸시는 다시 생기지 않는다. 콕 찌르기는 한 번 더 할 수 있게 된다.
-- 직접 찌른 기록도 함께 사라지므로, 찌른 지 24시간이 지나지 않았고 자동 응답 리마인드가 아직 나가지 않은 신청은
-- 다시 배포한 직후 자동 리마인드가 나갈 수 있다.
-- =============================================================================
-- DROP INDEX idx_coffee_chat_requests_status_confirmed_start ON coffee_chat_requests;
-- DROP INDEX idx_coffee_chat_requests_status_response_due ON coffee_chat_requests;
-- DROP TABLE IF EXISTS coffee_chat_request_reminders;
