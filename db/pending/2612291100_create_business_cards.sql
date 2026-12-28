-- =============================================================================
-- 2026-12-29 · business_cards · business_card_interests 테이블 생성 (#854)
-- =============================================================================
-- 목적: 회원이 직접 입력하는 명함(소속·소개)과 관심사 목록을 저장하는 테이블 추가
--       이름·파트·기수·팀은 회원 활동 정보에서 조회하므로 저장하지 않는다
-- 선행: 없음
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
--       affiliation_name(100)·관심사 name(100) 길이는 기획 확정값이 아닌 기술적 한도다
-- =============================================================================

-- [1] 명함 테이블 생성 (회원당 1행)
START TRANSACTION;

CREATE TABLE IF NOT EXISTS business_cards (
    business_card_id BIGINT       NOT NULL AUTO_INCREMENT,
    member_id        BIGINT       NOT NULL,
    affiliation_type VARCHAR(32)  NULL,
    affiliation_name VARCHAR(100) NULL,
    introduction     VARCHAR(300) NULL,
    created_at       DATETIME(6)  NOT NULL,
    updated_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (business_card_id),
    UNIQUE KEY uq_business_cards_member (member_id),
    CONSTRAINT fk_business_cards_member
        FOREIGN KEY (member_id) REFERENCES members (member_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- [2] 명함 관심사 테이블 생성 (display_order = 입력 순서, 0부터)
START TRANSACTION;

CREATE TABLE IF NOT EXISTS business_card_interests (
    business_card_interest_id BIGINT       NOT NULL AUTO_INCREMENT,
    business_card_id          BIGINT       NOT NULL,
    display_order             INT          NOT NULL,
    name                      VARCHAR(100) NOT NULL,
    PRIMARY KEY (business_card_interest_id),
    UNIQUE KEY uq_business_card_interests_card_order (business_card_id, display_order),
    CONSTRAINT fk_business_card_interests_card
        FOREIGN KEY (business_card_id) REFERENCES business_cards (business_card_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('business_cards', 'business_card_interests');

-- 기대값: 2

SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN ('uq_business_cards_member', 'uq_business_card_interests_card_order')
GROUP BY TABLE_NAME, INDEX_NAME;

-- 기대값: 2행
--   business_cards          / uq_business_cards_member              / member_id
--   business_card_interests / uq_business_card_interests_card_order / business_card_id,display_order
