-- =============================================================================
-- 2026-12-29 · business_cards · business_card_interests 테이블 생성 (#854)
-- =============================================================================
-- 목적: 회원이 직접 입력하는 명함(소속·소개)과 관심사 목록을 저장하는 테이블 추가
--       이름·파트·기수·팀은 회원 활동 정보에서 조회하므로 저장하지 않는다
--       is_public 은 명함 공개 여부다. 처음 등록할 때 앱이 공개(1)로 저장하고 회원이 바꾼다
-- 선행: 없음
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
--       affiliation_name(100)·관심사 name(100) 길이는 기획 확정값이 아닌 기술적 한도다
--       회원을 영구 삭제하면 명함·관심사는 외래키 ON DELETE CASCADE 로 함께 삭제된다(별도 삭제 코드 없음)
--       테이블이 이미 있으면 CREATE TABLE IF NOT EXISTS 가 건너뛰어 외래키가 생기지 않는다
--       (로컬에서 ddl-auto=update 로 앱을 먼저 띄우면 Hibernate 가 외래키 없는 테이블을 만든다)
--       이때 VERIFY 의 외래키 조회가 0행이고 회원을 영구 삭제해도 명함이 남는다
--       로컬에서는 business_card_interests, business_cards 순서로 지운 뒤 이 SQL 을 다시 적용한다
--       dev·prod 는 ddl-auto=validate 라 테이블이 자동으로 만들어지지 않는다
-- =============================================================================

-- [1] 명함 테이블 생성 (회원당 1행)
START TRANSACTION;

CREATE TABLE IF NOT EXISTS business_cards (
    business_card_id BIGINT       NOT NULL AUTO_INCREMENT,
    member_id        BIGINT       NOT NULL,
    affiliation_type VARCHAR(32)  NULL,
    affiliation_name VARCHAR(100) NULL,
    introduction     VARCHAR(300) NULL,
    is_public        BIT(1)       NOT NULL,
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

SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'business_cards'
  AND COLUMN_NAME = 'is_public';

-- 기대값: 1행, is_public / bit / NO / NULL (기본값 없음)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN ('uq_business_cards_member', 'uq_business_card_interests_card_order')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE;

-- 기대값: 2행, NON_UNIQUE 는 모두 0 (유니크 인덱스)
--   business_cards          / uq_business_cards_member              / 0 / member_id
--   business_card_interests / uq_business_card_interests_card_order / 0 / business_card_id,display_order

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, kcu.COLUMN_NAME,
       rc.REFERENCED_TABLE_NAME, kcu.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE kcu
  ON kcu.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND kcu.CONSTRAINT_NAME = rc.CONSTRAINT_NAME
 AND kcu.TABLE_NAME = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('business_cards', 'business_card_interests')
ORDER BY rc.TABLE_NAME;

-- 기대값: 2행, DELETE_RULE 은 모두 CASCADE (0행이면 테이블이 이 SQL 보다 먼저 만들어진 것이다. 헤더 주의 참고)
--   business_card_interests / fk_business_card_interests_card / business_card_id / business_cards / business_card_id / CASCADE
--   business_cards          / fk_business_cards_member        / member_id        / members        / member_id        / CASCADE
