-- =============================================================================
-- 2026-12-18 · 롤페와 함께 초대장(gift) 테이블 추가 (#836)
-- =============================================================================
-- 목적: "롤페와 함께 초대장 보내기"의 저장 테이블 rolling_paper_gifts 생성.
--       받는 사람을 모른 채 롤페를 먼저 쓰고 링크(token)로 공유한다. 받히면 rolling_papers 로 전환(받기는 다음 PR).
-- 선행: 2611301146_rolling_papers, 2612032100_rolling_paper_participants (참여자 id 를 sender_id 로 참조)
-- 후행: 받기 구현 PR(#837 예정)에서 status=CLAIMED, rolling_paper_id, claimed_at 를 사용
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 RollingPaperGiftEntity 와 정확히 일치한다.
--       물리 FK 는 두지 않는다(레포 관례: FK 가 있으면 참여자 영구 삭제·탈퇴가 막힌다).
--       token 은 대소문자 구분 UNIQUE 를 위해 utf8mb4_bin 으로 둔다(생성기는 소문자+숫자만 쓴다).
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] rolling_paper_gifts 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS rolling_paper_gifts (
    rolling_paper_gift_id BIGINT       NOT NULL AUTO_INCREMENT,
    cohort_id             BIGINT       NOT NULL,
    sender_id             BIGINT       NOT NULL,
    recipient_name        VARCHAR(10)  NOT NULL,
    stationery            VARCHAR(50)  NOT NULL,
    visibility            VARCHAR(50)  NOT NULL,
    content               VARCHAR(200) NOT NULL,
    token                 VARCHAR(16)  NOT NULL COLLATE utf8mb4_bin,
    status                VARCHAR(10)  NOT NULL,
    request_key           VARCHAR(36)  NOT NULL,
    rolling_paper_id      BIGINT       NULL,
    sent_at               DATETIME(6)  NULL,
    claimed_at            DATETIME(6)  NULL,
    created_at            DATETIME(6)  NULL,
    updated_at            DATETIME(6)  NULL,
    PRIMARY KEY (rolling_paper_gift_id),
    CONSTRAINT uk_rolling_paper_gifts_sender_request UNIQUE (sender_id, request_key),
    CONSTRAINT uk_rolling_paper_gifts_token UNIQUE (token),
    CONSTRAINT uk_rolling_paper_gifts_rolling_paper UNIQUE (rolling_paper_id),
    INDEX idx_rolling_paper_gifts_sender (sender_id, cohort_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='롤페와 함께 초대장(gift). 받는 사람을 모른 채 쓰고 링크로 공유, 받히면 rolling_papers 로 전환';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_gifts';
-- 기대값: 1

SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_gifts'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대: PRIMARY(rolling_paper_gift_id, NON_UNIQUE=0)
--       uk_rolling_paper_gifts_sender_request(sender_id,request_key, NON_UNIQUE=0)
--       uk_rolling_paper_gifts_token(token, NON_UNIQUE=0)
--       uk_rolling_paper_gifts_rolling_paper(rolling_paper_id, NON_UNIQUE=0)
--       idx_rolling_paper_gifts_sender(sender_id,cohort_id,status, NON_UNIQUE=1)

SELECT COLUMN_NAME, COLLATION_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_gifts'
  AND COLUMN_NAME = 'token';
-- 기대: token, utf8mb4_bin

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 테이블을 사용하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 테이블이 없으면 기동 실패)
--
--   DROP TABLE IF EXISTS rolling_paper_gifts;
