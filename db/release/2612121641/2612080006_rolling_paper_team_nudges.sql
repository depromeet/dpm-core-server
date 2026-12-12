-- =============================================================================
-- 2026-12-08 · 롤링페이퍼 팀 격려 푸시 기록 테이블 추가 (#773)
-- =============================================================================
-- 목적: 같은 팀원에게 롤페를 쓴 팀원이 절반(올림) 이상이 되면 아직 안 쓴 팀원에게 격려 푸시를 보내는데,
--       그 발송을 팀당 이벤트 기간 1회로 제한하려고 발송 기록을 저장한다.
-- 선행: teams (team_id 논리 참조). rolling_papers·rolling_paper_members 와 독립적인 신규 테이블.
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       새 테이블만 추가하므로 기존 코드에 영향이 없다.
--       컬럼 타입·이름은 RollingPaperTeamNudgeEntity 와 정확히 일치한다.
--       물리 FK 는 걸지 않는다 (레포 관례). team_id 는 teams.team_id 논리 참조다.
--       기록은 애플리케이션에서 INSERT IGNORE(onDuplicateKeyIgnore)로 저장하며, UNIQUE(team_id) 로 팀당 1회를 보장한다.
--       MySQL DDL은 암묵적으로 COMMIT되므로 START TRANSACTION으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] rolling_paper_team_nudges 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS rolling_paper_team_nudges (
    rolling_paper_team_nudge_id BIGINT      NOT NULL AUTO_INCREMENT,
    team_id                     BIGINT      NOT NULL COMMENT 'teams.team_id (팀당 1회)',
    sent_at                     DATETIME(6) NOT NULL COMMENT '발송 기록 시각(UTC)',
    PRIMARY KEY (rolling_paper_team_nudge_id),
    CONSTRAINT uk_rolling_paper_team_nudges_team UNIQUE (team_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='롤링페이퍼 팀 격려 푸시 발송 기록 (팀당 1회)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_team_nudges';
-- 기대: rolling_paper_team_nudges (1행)

SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_team_nudges'
ORDER BY ORDINAL_POSITION;
-- 기대:
--   rolling_paper_team_nudge_id bigint NO / team_id bigint NO / sent_at datetime(6) NO

SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_paper_team_nudges'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대:
--   PRIMARY(rolling_paper_team_nudge_id, 0)
--   uk_rolling_paper_team_nudges_team(team_id, 0)

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
--   DROP TABLE IF EXISTS rolling_paper_team_nudges;
