-- =============================================================================
-- 2026-12-18 · 결석 사유서 유형·승인 결과·승인 시각 컬럼 추가 (#826)
-- =============================================================================
-- 목적: 19기 출석 규정에 따라 사유 유형별 승인 결과를 저장한다.
--       reason_type    : 사유 유형(CODING_TEST_JOB, BUSINESS_TRIP, FAMILY_WEDDING, FAMILY_FUNERAL, MARRIAGE_MEETING)
--       review_outcome : 승인 결과(EXCUSED, LATE_ALLOWANCE, LIMIT_EXCEEDED_ABSENT). 승인 상태에서만 값이 있다.
--       approved_at    : 운영진 승인 완료 시각. 지각 인정 한도(회원·기수별 2회)를 승인 순서로 셀 때 쓴다.
--       idx_absence_reasons_member_status : 회원별 승인 사유서 집계용 인덱스.
-- 선행: 없음 (#825 image content_sha256 SQL 과 독립)
-- 후행: 없음. 기존 행은 모두 NULL 로 둔다(일괄 보정 없음).
--       - 기존 승인 사유서는 review_outcome NULL → 지각 인정 사용 횟수에 넣지 않고, 출석(인정결석)도 바꾸지 않는다.
--       - 기존 사유서의 유형은 내용이 선택지 문자열과 정확히 같을 때만 앱이 읽을 때 판단한다(DB 값은 바꾸지 않음).
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포. NULL 허용 컬럼·인덱스 추가라 구버전 앱도 그대로 동작한다.
--       롤백 시 앱만 되돌리면 된다. 다만 새 앱이 남긴 값은 구버전 앱이 쓰지 않으므로,
--       롤백 후 다시 배포할 때 그 사이 구버전 앱으로 처리한 승인은 review_outcome 이 NULL 로 남는다.
-- =============================================================================

-- [1] absence_reasons.reason_type
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'absence_reasons'
      AND COLUMN_NAME  = 'reason_type'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE absence_reasons ADD COLUMN reason_type VARCHAR(50) NULL',
    'SELECT ''absence_reasons.reason_type already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [2] absence_reasons.review_outcome
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'absence_reasons'
      AND COLUMN_NAME  = 'review_outcome'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE absence_reasons ADD COLUMN review_outcome VARCHAR(50) NULL',
    'SELECT ''absence_reasons.review_outcome already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [3] absence_reasons.approved_at
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'absence_reasons'
      AND COLUMN_NAME  = 'approved_at'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE absence_reasons ADD COLUMN approved_at DATETIME(6) NULL',
    'SELECT ''absence_reasons.approved_at already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [4] idx_absence_reasons_member_status (member_id, status)
START TRANSACTION;

SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'absence_reasons'
      AND INDEX_NAME   = 'idx_absence_reasons_member_status'
);
SET @sql = IF(@idx_exists = 0,
    'CREATE INDEX idx_absence_reasons_member_status ON absence_reasons (member_id, status)',
    'SELECT ''idx_absence_reasons_member_status already exists'''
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
  AND TABLE_NAME   = 'absence_reasons'
  AND COLUMN_NAME IN ('reason_type', 'review_outcome', 'approved_at')
ORDER BY COLUMN_NAME;
-- 기대값: approved_at datetime(6) YES / reason_type varchar(50) YES / review_outcome varchar(50) YES

SELECT INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'absence_reasons'
  AND INDEX_NAME   = 'idx_absence_reasons_member_status'
ORDER BY SEQ_IN_INDEX;
-- 기대값: 2행, member_id / status

SELECT
    SUM(reason_type IS NOT NULL)    AS with_type,
    SUM(review_outcome IS NOT NULL) AS with_outcome,
    SUM(approved_at IS NOT NULL)    AS with_approved_at
FROM absence_reasons;
-- 기대값: 적용 직후 0, 0, 0 (기존 데이터는 보정하지 않음)

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 앱을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 앱 롤백만으로 충분하므로 보통은 실행하지 않는다. 컬럼을 지우면 승인 결과·순서 기록이 사라진다.
-- =============================================================================
-- DROP INDEX idx_absence_reasons_member_status ON absence_reasons;
-- ALTER TABLE absence_reasons DROP COLUMN approved_at;
-- ALTER TABLE absence_reasons DROP COLUMN review_outcome;
-- ALTER TABLE absence_reasons DROP COLUMN reason_type;
