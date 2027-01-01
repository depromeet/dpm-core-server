-- =============================================================================
-- 2026-12-29 · 커피챗 홈 이벤트 배너 테이블 추가 (#866)
-- =============================================================================
-- 목적: 운영진이 기수별로 등록하는 커피챗 홈 배너(이미지·문구·이동 링크·노출 기간·표시 순서) 저장
-- 선행: 없음 (images 테이블은 2610021200_images.sql 로 이미 적용됨)
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatBannerEntity 와 정확히 일치한다.
--       물리 FK 는 두지 않는다(레포 관례). cohort_id 는 cohorts, image_id 는 images 의 행을 가리킨다.
--       start_at <= 현재 < end_at 인 배너만 노출한다(종료 시각은 포함하지 않는다).
--       노출은 display_order 오름차순, 같으면 coffee_chat_banner_id 오름차순으로 최대 3개다.
--       text VARCHAR(255), link_url VARCHAR(2048) 은 기획에서 정한 글자 수가 아니라 저장 가능한 최대 길이(기술적 한도)다.
--       link_url 은 애플리케이션이 https 주소만 저장한다. DB 제약으로 강제하지 않으므로 수동으로 넣지 않는다.
--       start_at, end_at 은 애플리케이션이 마이크로초 단위로 맞춰 1900-01-01 ~ 9999-12-31(UTC) 안의 값만 저장한다.
--       이 범위는 DATETIME 저장 범위 안쪽으로 잡은 기술적 한도다(하한은 그레고리력 전환 이후로 둔다).
--       display_order 는 INT 범위 전체를 쓴다(음수 포함).
--       cohort_id 로 기수를 참조하므로 배너가 남아 있는 기수는 삭제되지 않는다(기수 삭제 전 참조 검사 대상).
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_banners 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_banners (
    coffee_chat_banner_id BIGINT        NOT NULL AUTO_INCREMENT,
    cohort_id             BIGINT        NOT NULL COMMENT '배너를 노출할 기수',
    image_id              BIGINT        NOT NULL COMMENT '배너 이미지 (images.image_id)',
    text                  VARCHAR(255)  NOT NULL COMMENT '배너 문구',
    link_url              VARCHAR(2048) NOT NULL COMMENT '배너를 눌렀을 때 이동할 https 주소',
    start_at              DATETIME(6)   NOT NULL COMMENT '노출 시작 시각 (포함)',
    end_at                DATETIME(6)   NOT NULL COMMENT '노출 종료 시각 (미포함)',
    display_order         INT           NOT NULL COMMENT '표시 순서. 작을수록 먼저 노출',
    created_at            DATETIME(6)   NOT NULL,
    updated_at            DATETIME(6)   NOT NULL,
    PRIMARY KEY (coffee_chat_banner_id),
    INDEX idx_coffee_chat_banners_cohort_order (cohort_id, display_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 홈 이벤트 배너 (기수별, 노출 기간 안의 배너만 최대 3개 노출)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'coffee_chat_banners';
-- 기대값: 1

SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'coffee_chat_banners'
ORDER BY ORDINAL_POSITION;
-- 기대: coffee_chat_banner_id bigint / cohort_id bigint / image_id bigint / text varchar(255)
--       / link_url varchar(2048) / start_at datetime(6) / end_at datetime(6) / display_order int
--       / created_at datetime(6) / updated_at datetime(6), 모두 NOT NULL(IS_NULLABLE = NO)

SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'coffee_chat_banners'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대: PRIMARY(coffee_chat_banner_id, NON_UNIQUE=0)
--       idx_coffee_chat_banners_cohort_order(cohort_id,display_order, NON_UNIQUE=1)

-- =============================================================================
-- ROLLBACK
-- =============================================================================
-- 배너 기능을 되돌린 뒤에만 실행한다. 배너가 참조하던 images 행과 버킷 객체는 지워지지 않는다.
--
--  DROP TABLE IF EXISTS coffee_chat_banners;
-- =============================================================================
