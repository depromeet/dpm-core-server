-- =============================================================================
-- 2026-11-30 · 롤링페이퍼 테이블 추가 (#766)
-- =============================================================================
-- 목적: 디퍼 롤링페이퍼(크리스마스 이벤트)의 저장 테이블 rolling_papers 생성.
-- 선행: 없음
-- 후행: #767 작성, #768~#770 조회, #772 신고 (전부 이 테이블 사용)
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 RollingPaperEntity 와 정확히 일치한다.
--       같은 사람에게 여러 장 허용 → (sender_id, receiver_id) UNIQUE 는 두지 않는다.
--       중복 전송 방지는 (sender_id, request_key) UNIQUE 로만 막는다.
--       deleted_at 은 운영진이 신고된 글을 숨길 때만 쓰며, 모든 조회는 deleted_at IS NULL 을 건다.
--       MySQL DDL은 암묵적으로 COMMIT되므로 START TRANSACTION으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] rolling_papers 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS rolling_papers (
    rolling_paper_id BIGINT       NOT NULL AUTO_INCREMENT,
    sender_id        BIGINT       NOT NULL,
    receiver_id      BIGINT       NOT NULL,
    cohort_id        BIGINT       NOT NULL,
    stationery       VARCHAR(50)  NOT NULL,
    visibility       VARCHAR(50)  NOT NULL,
    content          VARCHAR(200) NOT NULL,
    is_reply         BIT(1)       NOT NULL DEFAULT b'0',
    request_key      VARCHAR(36)  NOT NULL,
    read_at          DATETIME(6)  NULL,
    created_at       DATETIME(6)  NULL,
    updated_at       DATETIME(6)  NULL,
    deleted_at       DATETIME(6)  NULL,
    PRIMARY KEY (rolling_paper_id),
    CONSTRAINT uk_rolling_papers_sender_request UNIQUE (sender_id, request_key),
    INDEX idx_rolling_papers_receiver (receiver_id, created_at),
    INDEX idx_rolling_papers_sender (sender_id, created_at),
    INDEX idx_rolling_papers_reply (sender_id, receiver_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='디퍼 롤링페이퍼 메시지 (크리스마스 이벤트, 같은 사람에게 여러 장 허용)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_papers';
-- 기대값: 1

SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_papers'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대: PRIMARY(rolling_paper_id, NON_UNIQUE=0)
--       uk_rolling_papers_sender_request(sender_id,request_key, NON_UNIQUE=0)
--       idx_rolling_papers_receiver / idx_rolling_papers_sender / idx_rolling_papers_reply (NON_UNIQUE=1)

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 테이블을 사용하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 테이블이 없으면 기동 실패)
--
--   DROP TABLE IF EXISTS rolling_papers;
