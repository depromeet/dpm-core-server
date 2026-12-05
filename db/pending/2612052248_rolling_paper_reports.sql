-- =============================================================================
-- 2026-12-05 · 롤링페이퍼 신고 테이블 추가 (#772)
-- =============================================================================
-- 목적: 롤링페이퍼 신고를 저장한다(운영진 알림/조치는 없고 저장만, 조치는 이후 어드민에서).
--       같은 롤페를 같은 참여자가 두 번 신고하지 못하도록 UNIQUE 로 1회 제한한다.
-- 선행: rolling_papers, rolling_paper_members (2612042110 까지 적용돼 있어야 한다. 논리 참조 대상)
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       새 테이블만 추가하므로 기존 코드에 영향이 없다.
--       컬럼 타입·이름은 RollingPaperReportEntity 와 정확히 일치한다.
--       물리 FK 는 걸지 않는다 (레포 관례). rolling_paper_id, reporter_id 는 논리 참조다.
--       reporter_id 는 rolling_paper_members.rolling_paper_member_id(참여자 id)다. rolling_papers 의 sender_id/receiver_id 와 같은 기준.
--       rolling_paper_id 단독 조회는 UNIQUE 선두 컬럼이 커버하므로 별도 인덱스를 두지 않고, reporter_id 에만 인덱스를 둔다
--       (회원 영구 삭제 시 reporter_id 로 신고를 정리한다).
--       MySQL DDL은 암묵적으로 COMMIT되므로 START TRANSACTION으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] rolling_paper_reports 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS rolling_paper_reports (
    rolling_paper_report_id BIGINT       NOT NULL AUTO_INCREMENT,
    rolling_paper_id         BIGINT       NOT NULL COMMENT 'rolling_papers.rolling_paper_id (신고 대상 글)',
    reporter_id              BIGINT       NOT NULL COMMENT 'rolling_paper_members.rolling_paper_member_id (신고한 참여자)',
    reason                   VARCHAR(50)  NOT NULL COMMENT 'ABUSE/SEXUAL/SPAM/PRIVACY/ETC',
    detail                   VARCHAR(100) NULL     COMMENT '직접 입력 사유 (reason=ETC 일 때만, 아니면 NULL)',
    created_at               DATETIME(6)  NULL,
    PRIMARY KEY (rolling_paper_report_id),
    CONSTRAINT uk_rolling_paper_reports_paper_reporter UNIQUE (rolling_paper_id, reporter_id),
    INDEX idx_rolling_paper_reports_reporter (reporter_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='롤링페이퍼 신고 (같은 글·같은 참여자는 1회만)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_reports';
-- 기대: rolling_paper_reports (1행)

-- 컬럼 타입·널 여부가 엔티티(validate)와 맞는지 확인
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_reports'
ORDER BY ORDINAL_POSITION;
-- 기대:
--   rolling_paper_report_id bigint NO / rolling_paper_id bigint NO / reporter_id bigint NO /
--   reason varchar(50) NO / detail varchar(100) YES / created_at datetime(6) YES

SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_reports'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대:
--   PRIMARY(rolling_paper_report_id, 0)
--   uk_rolling_paper_reports_paper_reporter(rolling_paper_id,reporter_id, 0)
--   idx_rolling_paper_reports_reporter(reporter_id, 1)

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 테이블을 참조하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 테이블이 없으면 기동 실패)
--
--   DROP TABLE IF EXISTS rolling_paper_reports;
