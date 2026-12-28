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
--       롤백 시 앱만 되돌리면 된다. 구버전 앱은 세 컬럼을 읽지도 지우지도 않는다.
--       - 롤백 기간에 구버전 앱으로 승인한 건은 구 규정(인정결석)으로 처리된다. 처음 승인한 건은 review_outcome 이 NULL
--         (규정 도입 전 승인과 같은 취급)이고, 새 앱 승인 뒤 구버전 앱에서 반려·재승인한 건은 예전 review_outcome·approved_at 이
--         남아 새 규정 승인처럼 보일 수 있다. 재배포 전 ROLLBACK CHECK [4] 로 롤백 기간의 승인을 모두 찾아 운영진이 확인한다.
--         불참한 회원은 결석으로 반려(finalAttendanceStatus=ABSENT)한 뒤 다시 승인해 새 규정을 적용한다.
--         실제로 참여한 회원은 그 출석 상태로 반려하고 다시 승인하지 않는다(다시 승인하면 결과가 나빠진다). 구버전 앱은 승인할 때
--         기존 출석을 인정결석으로 덮어쓰므로 참여 여부는 운영진이 따로 확인한다.
--         재심사만 하면 NULL 인 건은 바뀌지 않고, 값이 남은 건은 롤백 전 approved_at 이 유지돼 승인 순서가 틀어진다.
--       - 구버전 앱은 반려·재제출 때 review_outcome·approved_at 을 지우지 않는다. 새 앱은 승인 상태가 아닌 행의 두 값을
--         읽지 않으므로 동작에는 영향이 없고, ROLLBACK CHECK [3] 으로 건수만 확인한다.
--       - 새 앱이 지각 인정(LATE_ALLOWANCE)으로 승인한 건을 구버전 앱에서 반려 후 재승인하거나 인정결석으로 바꾸면
--         review_outcome 은 LATE_ALLOWANCE 인데 출석은 EXCUSED_ABSENT 가 될 수 있다.
--         재배포 전 아래 ROLLBACK CHECK [1] 로 확인하고, 출석만 어긋난 건은 운영진이 재심사로 맞추고
--         구버전 앱에서 다시 승인된 건은 [4] 절차를 따른다(일괄 UPDATE 하지 않음).
--       - 구버전 앱은 사유서 내용을 바꿀 때 reason_type 을 지우지 않는다. 롤백 기간에 내용이 자유 입력으로 바뀌면
--         예전 유형이 남아 재배포 후 그 유형으로 승인될 수 있다(선택지 문구로 바뀐 건은 문구의 유형이 우선이라 영향 없음).
--         재배포 전 ROLLBACK CHECK [2] 로 롤백 기간에 바뀐 자유 입력 건을 찾아 운영진이 유형을 확인한다.
--         운영진이 자유 입력에 직접 정한 유형도 같은 모양이므로 일괄 초기화하지 않는다.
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
-- ROLLBACK CHECK (읽기 전용 — 앱 롤백 후 재배포 전에만 확인)
-- =============================================================================
-- [1] 승인 결과와 실제 출석이 어긋난 승인 건
-- SELECT r.absence_reason_id, r.session_id, r.member_id, r.review_outcome, a.status AS attendance_status
-- FROM absence_reasons r
-- JOIN sessions s ON s.session_id = r.session_id AND s.deleted_at IS NULL
-- JOIN attendances a ON a.session_id = r.session_id AND a.member_id = r.member_id AND a.deleted_at IS NULL
-- WHERE r.status = 'APPROVED'
--   AND r.review_outcome IS NOT NULL
--   AND a.status <> CASE r.review_outcome
--       WHEN 'EXCUSED' THEN 'EXCUSED_ABSENT' WHEN 'LATE_ALLOWANCE' THEN 'LATE' ELSE 'ABSENT' END
--   AND NOT (r.review_outcome = 'LATE_ALLOWANCE' AND a.status = 'LATE_AND_EARLY_LEAVE'); -- 지각 인정 + 조퇴(#827)
-- 기대값: 0행
--
-- [2] 롤백 기간(@rollback_started_at 이후, UTC)에 자유 입력으로 바뀌었는데 예전 유형이 남은 건. 운영진이 유형을 확인한다.
-- SET @rollback_started_at = '2026-12-31 00:00:00';
-- SELECT r.absence_reason_id, r.session_id, r.member_id, r.status, r.reason_type, r.contents, r.updated_at
-- FROM absence_reasons r
-- WHERE r.reason_type IS NOT NULL
--   AND r.updated_at >= @rollback_started_at
--   AND r.contents NOT IN ('코딩 테스트·취업 활동', '회사 출장·워크숍', '가족 결혼', '가족 장례', '본인 상견례');
--
-- [3] 승인 상태가 아닌데 승인 결과가 남은 건(구버전 앱의 반려·재제출). 새 앱은 읽지 않으므로 정정 불필요, 건수만 확인한다.
-- SELECT COUNT(*) FROM absence_reasons WHERE status <> 'APPROVED' AND (review_outcome IS NOT NULL OR approved_at IS NOT NULL);
--
-- [4] 롤백 기간에 구버전 앱으로 승인된 건(구 규정 적용). 불참한 회원은 결석으로 반려한 뒤 다시 승인하고, 참여한 회원은 그 출석 상태로 반려만 한다
--     (review_outcome·approved_at 이 남은 건도 같다. 재심사만 하면 롤백 전 승인 시각이 유지된다).
-- SELECT r.absence_reason_id, r.session_id, r.member_id, r.contents, r.review_outcome, r.approved_at, r.updated_at
-- FROM absence_reasons r
-- JOIN sessions s ON s.session_id = r.session_id AND s.deleted_at IS NULL
-- WHERE r.status = 'APPROVED' AND r.updated_at >= @rollback_started_at;

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 앱을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 앱 롤백만으로 충분하므로 보통은 실행하지 않는다. 컬럼을 지우면 승인 결과·순서 기록이 사라진다.
-- =============================================================================
-- DROP INDEX idx_absence_reasons_member_status ON absence_reasons;
-- ALTER TABLE absence_reasons DROP COLUMN approved_at;
-- ALTER TABLE absence_reasons DROP COLUMN review_outcome;
-- ALTER TABLE absence_reasons DROP COLUMN reason_type;
