-- =============================================================================
-- 2026-12-30 · community_meetups 에 reminder_sent_at 컬럼·인덱스 추가
-- =============================================================================
-- 목적: 시작 1시간 전 리마인더 스케줄러(F3-06) 가 다중 노드 환경에서도 중복 발송하지 않도록
--       meetup 레코드에 발송 플래그를 둔다.
--       - reminder_sent_at: 발송 완료 시각(NULL 이면 미발송)
--       - idx_meetup_reminder_pending: 스케줄러 쿼리 매칭 인덱스
-- 선행: db/pending/2612282258_community_meetup_create.sql (기본 CRUD PR) 적용 완료 상태여야 한다.
-- 후행: 애플리케이션 ddl-auto: validate 이므로 이 스크립트 적용 후 배포한다.
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 기존 레코드는 NULL 로 초기화 → 과거 모임은 cron 윈도우(55~65 분 전) 밖이라 자연히 발송되지 않는다.
--       ddl-auto: validate 가 돌면 이 컬럼이 없는 이전 버전으로는 롤백할 수 없다.
--       MySQL DDL 은 암묵 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
-- =============================================================================

START TRANSACTION;

-- 컬럼 추가
ALTER TABLE community_meetups
    ADD COLUMN reminder_sent_at DATETIME(6) NULL
        COMMENT '시작 1시간 전 리마인드 발송 완료 시각 (NULL=미발송)';

-- 스케줄러 전용 인덱스 (status IN (OPEN,FULL) AND deleted_at IS NULL AND meet_at BETWEEN ? AND ? AND reminder_sent_at IS NULL)
CREATE INDEX idx_meetup_reminder_pending
    ON community_meetups (status, deleted_at, meet_at, reminder_sent_at);

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
-- [1] 컬럼 존재
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'community_meetups'
  AND COLUMN_NAME = 'reminder_sent_at';
-- 기대: reminder_sent_at / datetime(6) / YES / '시작 1시간 전 리마인드 발송 완료 시각 (NULL=미발송)'

-- [2] 인덱스 존재 (4 컬럼)
SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'community_meetups'
  AND INDEX_NAME = 'idx_meetup_reminder_pending'
GROUP BY INDEX_NAME, NON_UNIQUE;
-- 기대: idx_meetup_reminder_pending / status,deleted_at,meet_at,reminder_sent_at / 1

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 컬럼을 참조하는 애플리케이션 버전(스케줄러·리마인더 플래그)을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티 컬럼이 없으면 기동 실패)
--
--   START TRANSACTION;
--   DROP INDEX idx_meetup_reminder_pending ON community_meetups;
--   ALTER TABLE community_meetups DROP COLUMN reminder_sent_at;
--   COMMIT;
