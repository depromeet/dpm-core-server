-- =============================================================================
-- 2026-12-20 · 롤페와 함께 초대장(gift) 보낸 목록에서 대기 중 롤페 지우기 (#844)
-- =============================================================================
-- 목적: rolling_paper_gifts 에 hidden_at 컬럼을 추가한다.
--       보낸 탭의 대기 중(pendingRollingPapers) 롤페를 "목록에서만" 숨기기 위한 값이다.
--       롤페와 링크(token)는 그대로라 이미 공유했다면 친구는 그대로 받을 수 있고, 받히면 rollingPapers 로 다시 보인다.
-- 선행: 2612181219_rolling_paper_gifts (rolling_paper_gifts 테이블)
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 RollingPaperGiftEntity.hiddenAt 과 정확히 일치한다(DATETIME(6) NULL).
--       상태 enum(DRAFT/SENT/CLAIMED)은 늘리지 않는다. 숨겨도 받기 가능한 SENT/DRAFT 그대로여야 하므로 별도 컬럼으로 둔다.
--       인덱스는 추가하지 않는다(기존 idx_rolling_paper_gifts_sender(sender_id,cohort_id,status) 로 좁힌 뒤 소량만 hidden_at 으로 거른다).
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       ADD COLUMN 은 information_schema 로 존재를 확인한 뒤 실행해 재실행에 안전하게 둔다.

-- -----------------------------------------------------------------------------
-- [1] rolling_paper_gifts.hidden_at 컬럼 추가 (DDL, 재실행 안전)
-- -----------------------------------------------------------------------------
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'rolling_paper_gifts'
      AND COLUMN_NAME = 'hidden_at'
);

SET @ddl := IF(
    @col_exists = 0,
    'ALTER TABLE rolling_paper_gifts ADD COLUMN hidden_at DATETIME(6) NULL COMMENT ''보낸 목록에서 숨긴 시각. NULL 이면 노출, 값이 있으면 pendingRollingPapers 에서 제외'' AFTER updated_at',
    'SELECT 1'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_gifts'
  AND COLUMN_NAME = 'hidden_at';
-- 기대: hidden_at, datetime(6), YES

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 컬럼을 참조하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 컬럼이 없으면 기동 실패)
--
--   ALTER TABLE rolling_paper_gifts DROP COLUMN hidden_at;
