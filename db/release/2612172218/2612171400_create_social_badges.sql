-- =============================================================================
-- 2026-12-17 · social_badges 테이블 생성 (#소셜뱃지)
-- =============================================================================
-- 목적: 멤버 명함에 노출할 소셜 링크(GitHub, LinkedIn 등)를 저장하는 테이블 추가
-- 선행: 없음
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
-- =============================================================================

-- [1] 테이블 생성
START TRANSACTION;

CREATE TABLE IF NOT EXISTS social_badges (
    social_badge_id BIGINT       NOT NULL AUTO_INCREMENT,
    member_id       BIGINT       NOT NULL,
    type            VARCHAR(32)  NOT NULL,
    url             VARCHAR(2048) NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (social_badge_id),
    UNIQUE KEY uq_social_badges_member_type (member_id, type),
    INDEX idx_social_badges_member_id (member_id),
    CONSTRAINT fk_social_badges_member
        FOREIGN KEY (member_id) REFERENCES members (member_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'social_badges';

-- 기대값: 1
