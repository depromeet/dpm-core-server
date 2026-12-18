-- =============================================================================
-- 2026-12-18 · social_badges 타입 개편: BLOG 삭제, INSTAGRAM/GENERAL 추가 (#소셜뱃지)
-- =============================================================================
-- 목적:
--   1) 기존 BLOG 타입 데이터 제거 (INSTAGRAM 으로 교체되므로 수동 재등록 필요)
--   2) UNIQUE(member_id, type) 제약 제거 — GENERAL 타입은 멤버당 여러 개 허용
--      소셜 타입 중복은 application 레이어(SocialBadgeCommandService)에서 차단
-- 선행: 2612171400_create_social_badges.sql
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
-- =============================================================================

START TRANSACTION;

-- [1] 기존 BLOG 타입 데이터 삭제
DELETE FROM social_badges WHERE type = 'BLOG';

-- [2] UNIQUE(member_id, type) 제약 제거 (idempotent)
SET @has_idx = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'social_badges'
      AND INDEX_NAME   = 'uq_social_badges_member_type'
);
SET @ddl = IF(@has_idx > 0,
    'ALTER TABLE social_badges DROP INDEX uq_social_badges_member_type',
    'SELECT ''index already removed''');
PREPARE _stmt FROM @ddl;
EXECUTE _stmt;
DEALLOCATE PREPARE _stmt;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS blog_row_count
FROM social_badges
WHERE type = 'BLOG';
-- 기대값: 0

SELECT COUNT(*) AS unique_key_count
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'social_badges'
  AND INDEX_NAME   = 'uq_social_badges_member_type';
-- 기대값: 0
