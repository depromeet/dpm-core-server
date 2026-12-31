-- =============================================================================
-- 2026-12-29 · 커피챗 신청에 열람 시각·확정 일시·거절 사유 컬럼 추가 (#859)
-- =============================================================================
-- 목적: 받은 신청의 최초 열람, 수락(일정 확정), 거절, 철회를 저장할 수 있게 coffee_chat_requests 에
--       컬럼 4개와 인덱스 2개, CHECK 2개를 더한다. 새 테이블은 없다.
--       first_viewed_at      : 받은 회원이 신청을 처음 연 시각. 한 번 남으면 바꾸지 않는다(알림 읽음과는 별개).
--       confirmed_start_at   : 확정된 약속의 시작 시각. 수락할 때 고른 후보 일시다.
--       reject_reason        : 거절 사유 종류(SCHEDULE_MISMATCH, NO_CAPACITY, DIFFERENT_INTEREST, CUSTOM).
--       reject_reason_detail : 직접 입력(CUSTOM)한 사유 글. 300자 이하.
-- 선행: 2612291500_create_coffee_chat_requests.sql 이후 (그 파일이 만든 테이블을 바꾼다)
-- 후행: 없음. 기존 행은 네 컬럼 모두 NULL 로 둔다(보정 없음).
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatRequestEntity 와 정확히 일치한다.
--       NULL 허용 컬럼과 인덱스 추가라 이 스크립트만 먼저 적용해도 이전 버전 애플리케이션이 그대로 동작한다.
--       [되돌리기] 스키마는 그대로 두고 애플리케이션만 이전 버전으로 되돌릴 수 있는 것은 WITHDRAWN 행이 없을 때뿐이다.
--         이전 버전은 WITHDRAWN 상태를 읽지 못한다. 철회된 신청과 같은 요청 키로 신청을 다시 보내면 그 행을 읽다가 500 이 난다.
--         확인한 뒤 전환이 끝나기 전에 철회가 들어오면 행이 다시 생기므로, 신청 쓰기를 멈춘 뒤에 센다.
--         되돌리기 전에 아래 쿼리로 확인하고, 1건이라도 있으면 WITHDRAWN 을 읽을 수 있는 버전(이 변경을 포함한 버전)까지만 되돌린다.
--           SELECT COUNT(*) FROM coffee_chat_requests WHERE status = 'WITHDRAWN';
--         컬럼을 지우면 확정 일시와 열람·거절 기록이 사라진다.
--       [상태] status 에 WITHDRAWN(신청자가 응답 전에 거둠)이 추가된다. 컬럼 타입은 그대로이고 주석만 고친다.
--         WITHDRAWN 은 재신청 제한(7일)을 걸지 않고 보낸 대기 신청 수에서도 빠진다.
--         거절(REJECTED)의 재신청 제한은 지금처럼 status_changed_at 부터 센다. 수락·거절·철회 모두 이 값을 함께 바꾼다.
--       [확정] CONFIRMED 행에는 confirmed_start_at 이 반드시 있다(chk_coffee_chat_requests_confirmed_start).
--         수락 직전의 일정 충돌 검사는 두 참여자가 낀 CONFIRMED 행의 confirmed_start_at 을 읽는다.
--         이 값이 비면 충돌 검사에서 그 약속이 보이지 않으므로 DB 에서도 막는다.
--         적용 전에 이미 CONFIRMED 인 행이 있으면 CHECK 추가가 실패한다. 지금까지는 확정으로 바꾸는 기능이 없었으므로
--         그런 행은 손으로 넣은 시험 데이터뿐이다. 아래 PRECHECK 로 먼저 확인하고, 있으면 지우거나 일시를 채운 뒤 적용한다.
--       [거절 사유] 운영 확인용으로만 남긴다. 신청자를 포함해 어떤 API 응답과 알림에도 내보내지 않는다.
--         사유 글은 직접 입력(CUSTOM)일 때만 있다(chk_coffee_chat_requests_reject_detail).
--         CHECK 는 결과가 NULL 이어도 통과하므로, 사유 종류 없이 사유 글만 있는 행도 막도록 IS NOT NULL 을 함께 건다.
--       [회원 영구 삭제] 신청 행을 통째로 지우는 기존 정리가 그대로 적용된다. 새 컬럼만 따로 지울 것은 없다.
--       [시각] 새 DATETIME(6) 두 컬럼도 다른 컬럼과 같이 UTC 기준이다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       컬럼·인덱스·CHECK 가 이미 있으면 건너뛰므로 다시 실행해도 된다. 기존 구조를 보정하지는 않으므로 VERIFY 를 확인한다.
--
-- 인덱스
--   idx_coffee_chat_requests_requester_confirmed_start (requester_member_id, confirmed_start_at)
--   idx_coffee_chat_requests_receiver_confirmed_start  (receiver_member_id, confirmed_start_at)
--     수락 직전의 일정 충돌 검사: 두 참여자 각각이 신청자였거나 받은 회원이었던 확정 약속 중 시작 시각이
--     주어진 범위에 드는 것을 읽는다. 두 회원 행을 잠근 채로 실행하는 조회라 회원의 지난 신청 수와 무관하게
--     바로 찾도록 방향별로 하나씩 둔다. 확정되지 않은 신청은 confirmed_start_at 이 NULL 이라 범위 조건에 걸리지 않는다.
--     확정된 약속을 가까운 순으로 읽는 조회(후속 작업)에도 쓸 수 있다.
--
-- PRECHECK (읽기 전용, 적용 전에 확인)
--   SELECT COUNT(*) FROM coffee_chat_requests WHERE status = 'CONFIRMED';
--   기대값: 0. 0 이 아니면 [7] 의 CHECK 추가가 실패한다.
-- =============================================================================

-- [1] coffee_chat_requests.first_viewed_at
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND COLUMN_NAME  = 'first_viewed_at'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD COLUMN first_viewed_at DATETIME(6) NULL COMMENT ''받은 회원이 신청을 처음 연 시각. 열지 않았으면 NULL''',
    'SELECT ''coffee_chat_requests.first_viewed_at already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [2] coffee_chat_requests.confirmed_start_at
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND COLUMN_NAME  = 'confirmed_start_at'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD COLUMN confirmed_start_at DATETIME(6) NULL COMMENT ''확정된 약속의 시작 시각. 확정 전에는 NULL''',
    'SELECT ''coffee_chat_requests.confirmed_start_at already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [3] coffee_chat_requests.reject_reason
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND COLUMN_NAME  = 'reject_reason'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD COLUMN reject_reason VARCHAR(30) NULL COMMENT ''거절 사유 종류 (운영 확인용, 응답에 내보내지 않음)''',
    'SELECT ''coffee_chat_requests.reject_reason already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [4] coffee_chat_requests.reject_reason_detail
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND COLUMN_NAME  = 'reject_reason_detail'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD COLUMN reject_reason_detail VARCHAR(300) NULL COMMENT ''직접 입력한 거절 사유 글 (운영 확인용, 응답에 내보내지 않음)''',
    'SELECT ''coffee_chat_requests.reject_reason_detail already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [5] idx_coffee_chat_requests_requester_confirmed_start (requester_member_id, confirmed_start_at)
START TRANSACTION;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND INDEX_NAME   = 'idx_coffee_chat_requests_requester_confirmed_start'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_coffee_chat_requests_requester_confirmed_start ON coffee_chat_requests (requester_member_id, confirmed_start_at)',
    'SELECT ''idx_coffee_chat_requests_requester_confirmed_start already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [6] idx_coffee_chat_requests_receiver_confirmed_start (receiver_member_id, confirmed_start_at)
START TRANSACTION;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'coffee_chat_requests'
      AND INDEX_NAME   = 'idx_coffee_chat_requests_receiver_confirmed_start'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_coffee_chat_requests_receiver_confirmed_start ON coffee_chat_requests (receiver_member_id, confirmed_start_at)',
    'SELECT ''idx_coffee_chat_requests_receiver_confirmed_start already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [7] chk_coffee_chat_requests_confirmed_start
START TRANSACTION;

SET @chk_exists = (
    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
    WHERE CONSTRAINT_SCHEMA = DATABASE()
      AND TABLE_NAME        = 'coffee_chat_requests'
      AND CONSTRAINT_NAME   = 'chk_coffee_chat_requests_confirmed_start'
      AND CONSTRAINT_TYPE   = 'CHECK'
);
SET @sql = IF(@chk_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD CONSTRAINT chk_coffee_chat_requests_confirmed_start CHECK (status <> ''CONFIRMED'' OR confirmed_start_at IS NOT NULL)',
    'SELECT ''chk_coffee_chat_requests_confirmed_start already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [8] chk_coffee_chat_requests_reject_detail
START TRANSACTION;

SET @chk_exists = (
    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
    WHERE CONSTRAINT_SCHEMA = DATABASE()
      AND TABLE_NAME        = 'coffee_chat_requests'
      AND CONSTRAINT_NAME   = 'chk_coffee_chat_requests_reject_detail'
      AND CONSTRAINT_TYPE   = 'CHECK'
);
SET @sql = IF(@chk_exists = 0,
    'ALTER TABLE coffee_chat_requests ADD CONSTRAINT chk_coffee_chat_requests_reject_detail CHECK (reject_reason_detail IS NULL OR (reject_reason IS NOT NULL AND reject_reason = ''CUSTOM''))',
    'SELECT ''chk_coffee_chat_requests_reject_detail already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [9] status 컬럼 주석에 WITHDRAWN 추가 (타입과 NULL 여부는 그대로. 다시 실행해도 같은 결과다)
START TRANSACTION;

ALTER TABLE coffee_chat_requests
    MODIFY COLUMN status VARCHAR(30) NOT NULL COMMENT 'PENDING, CONFIRMED, REJECTED, EXPIRED, WITHDRAWN';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'coffee_chat_requests'
  AND COLUMN_NAME IN ('first_viewed_at', 'confirmed_start_at', 'reject_reason', 'reject_reason_detail', 'status')
ORDER BY COLUMN_NAME;

-- 기대값: 5행
--   confirmed_start_at datetime(6) YES / first_viewed_at datetime(6) YES /
--   reject_reason varchar(30) YES / reject_reason_detail varchar(300) YES / status varchar(30) NO

SELECT COUNT(*) AS column_count
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'coffee_chat_requests';

-- 기대값: 22 (기존 18개 + 4개)

SELECT INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'coffee_chat_requests'
  AND INDEX_NAME IN (
      'idx_coffee_chat_requests_requester_confirmed_start',
      'idx_coffee_chat_requests_receiver_confirmed_start'
  )
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;

-- 기대값: 2행, NON_UNIQUE 는 모두 1
--   idx_coffee_chat_requests_receiver_confirmed_start  : receiver_member_id,confirmed_start_at
--   idx_coffee_chat_requests_requester_confirmed_start : requester_member_id,confirmed_start_at

SELECT tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME        = 'coffee_chat_requests'
  AND tc.CONSTRAINT_TYPE   = 'CHECK'
ORDER BY tc.CONSTRAINT_NAME;

-- 기대값: 4행(기존 2개 + 2개), ENFORCED 는 모두 YES
--   chk_coffee_chat_requests_confirmed_start : status <> 'CONFIRMED' or confirmed_start_at is not null
--   chk_coffee_chat_requests_members         : requester_member_id <> receiver_member_id
--   chk_coffee_chat_requests_reject_detail   : reject_reason_detail is null or (reject_reason is not null and reject_reason = 'CUSTOM')
--   chk_coffee_chat_requests_round_no        : current_round_no >= 1

SELECT
    SUM(first_viewed_at IS NOT NULL)      AS with_first_viewed_at,
    SUM(confirmed_start_at IS NOT NULL)   AS with_confirmed_start_at,
    SUM(reject_reason IS NOT NULL)        AS with_reject_reason,
    SUM(reject_reason_detail IS NOT NULL) AS with_reject_reason_detail
FROM coffee_chat_requests;

-- 기대값: 적용 직후 모두 0 (행이 없으면 NULL). 기존 데이터는 보정하지 않는다.

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 애플리케이션을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 먼저 확인한다(읽기 전용. 그 사이 철회가 들어오지 않도록 신청 쓰기를 멈춘 뒤에 센다):
--   SELECT COUNT(*) FROM coffee_chat_requests WHERE status = 'WITHDRAWN';
--   0 이면 애플리케이션만 이전 버전으로 되돌리면 되고, 아래 DDL 은 보통 실행하지 않는다.
--   1 이상이면 애플리케이션을 WITHDRAWN 을 읽을 수 있는 버전(이 변경을 포함한 버전)까지만 되돌린다.
--   이전 버전은 WITHDRAWN 상태를 읽지 못해, 철회된 신청과 같은 요청 키로 신청을 다시 보내면 500 이 난다.
-- 컬럼을 지우면 확정 일시와 열람·거절 기록이 사라진다. CONFIRMED 행의 확정 일시도 함께 사라진다.
-- =============================================================================
-- ALTER TABLE coffee_chat_requests DROP CHECK chk_coffee_chat_requests_reject_detail;
-- ALTER TABLE coffee_chat_requests DROP CHECK chk_coffee_chat_requests_confirmed_start;
-- DROP INDEX idx_coffee_chat_requests_receiver_confirmed_start ON coffee_chat_requests;
-- DROP INDEX idx_coffee_chat_requests_requester_confirmed_start ON coffee_chat_requests;
-- ALTER TABLE coffee_chat_requests DROP COLUMN reject_reason_detail;
-- ALTER TABLE coffee_chat_requests DROP COLUMN reject_reason;
-- ALTER TABLE coffee_chat_requests DROP COLUMN confirmed_start_at;
-- ALTER TABLE coffee_chat_requests DROP COLUMN first_viewed_at;
