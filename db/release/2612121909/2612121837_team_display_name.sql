-- 2026-12-12 팀 표시명 및 19기 운영진팀·코어팀 등록
-- 목적: 회원 관리와 롤링페이퍼에서 같은 팀 이름을 사용한다.
-- 선행: cohorts, teams 존재. 배포 전 한 세션에서 순차 실행한다.
-- 후행: 서버 배포 후 두 API의 displayName 확인.
-- 검증: 19기에 각 표시명이 한 번씩 존재하고 기존 팀 번호가 유지되는지 확인.
-- 주의: DDL은 자동 커밋된다. 회원 소속과 권한은 변경하지 않는다.

-- [1] 기존 팀은 NULL이면 번호로 표시한다.
SET @ddl = IF(EXISTS(
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'teams' AND column_name = 'display_name'
), 'SELECT 1', 'ALTER TABLE teams ADD COLUMN display_name VARCHAR(50) NULL');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- [2] 일반 팀 번호와 겹치지 않도록 별도 번호 대역을 사용한다.
START TRANSACTION;
SET @cid = (SELECT cohort_id FROM cohorts WHERE value = '19' FOR UPDATE);
SET @base = (SELECT GREATEST(10000, COALESCE(MAX(number), 0)) FROM teams WHERE cohort_id = @cid);
SET @ms = FLOOR(UNIX_TIMESTAMP(NOW(3)) * 1000);
INSERT INTO teams (cohort_id, number, display_name, created_at, updated_at)
SELECT @cid, @base + opt.seq, opt.label, @ms, @ms
FROM (SELECT 1 AS seq, '운영진팀' AS label UNION ALL SELECT 2, '코어팀') opt
WHERE @cid IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM teams t WHERE t.cohort_id = @cid AND t.display_name = opt.label
);
COMMIT;

-- VERIFY
SELECT number, display_name FROM teams WHERE cohort_id = @cid ORDER BY number;
