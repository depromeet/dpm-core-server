-- =============================================================================
-- 2026-12-07 · refresh_tokens 외부인 토큰 지원 (#789)
-- =============================================================================
-- 목적: 롤링페이퍼 외부인(external_members) 로그인에서도 리프레시 토큰을 저장할 수 있게 한다.
--       member_id 를 NULL 허용으로 바꾸고 external_member_id 컬럼을 추가한다.
--       한 토큰은 회원 또는 외부인 중 정확히 하나를 소유자로 갖는다(CHECK).
-- 선행: 없음 (refresh_tokens 는 이미 존재)
-- 후행: 외부인 로그인·탈퇴 코드 배포 (이 SQL 선적용 필수)
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       현재 운영 중인 모든 토큰은 member_id 가 있으므로 NULL 허용으로 바꿔도 기존 데이터는 그대로 유효하다.
--       issued_member_id / continuation_member_id 는 회원 병합용이라 외부인에게 적용하지 않는다(그대로 유지).
--       token_hash UNIQUE·회전 로직은 그대로 동작한다.
--       MySQL DDL 은 암묵적 COMMIT 이므로 롤백 보장 안 됨. 각 스텝을 독립적으로 실행한다.
--       CHECK 제약은 MySQL 8.0.16+ 에서만 실제 검사된다 (현재 운영 8.4 LTS).

-- -----------------------------------------------------------------------------
-- [1] member_id NULL 허용
-- -----------------------------------------------------------------------------
ALTER TABLE refresh_tokens
    MODIFY COLUMN member_id BIGINT NULL COMMENT '회원이면 값, 외부인이면 NULL';

-- -----------------------------------------------------------------------------
-- [2] external_member_id 컬럼 추가
-- -----------------------------------------------------------------------------
ALTER TABLE refresh_tokens
    ADD COLUMN external_member_id BIGINT NULL COMMENT '외부인이면 값, 회원이면 NULL' AFTER member_id;

-- -----------------------------------------------------------------------------
-- [3] external_member_id 인덱스 (조회·삭제용)
-- -----------------------------------------------------------------------------
ALTER TABLE refresh_tokens
    ADD INDEX idx_rt_external_member_id (external_member_id);

ALTER TABLE refresh_tokens
    ADD INDEX idx_rt_external_member_device (external_member_id, device_id);

-- -----------------------------------------------------------------------------
-- [4] CHECK: 회원·외부인 중 정확히 하나
-- -----------------------------------------------------------------------------
ALTER TABLE refresh_tokens
    ADD CONSTRAINT chk_refresh_tokens_subject CHECK (
        (member_id IS NOT NULL AND external_member_id IS NULL)
        OR (member_id IS NULL AND external_member_id IS NOT NULL)
    );

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================

-- 컬럼 타입·널 여부 확인
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'refresh_tokens'
  AND COLUMN_NAME IN ('member_id', 'external_member_id')
ORDER BY ORDINAL_POSITION;
-- 기대:
--   member_id          bigint YES
--   external_member_id bigint YES

-- 인덱스 확인
SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'refresh_tokens'
  AND INDEX_NAME IN ('idx_rt_external_member_id', 'idx_rt_external_member_device')
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대:
--   idx_rt_external_member_device (external_member_id, device_id, 1)
--   idx_rt_external_member_id (external_member_id, 1)

-- CHECK 제약 확인
SELECT CONSTRAINT_NAME, CHECK_CLAUSE
FROM information_schema.CHECK_CONSTRAINTS
WHERE CONSTRAINT_SCHEMA = DATABASE()
  AND CONSTRAINT_NAME = 'chk_refresh_tokens_subject';
-- 기대: 1행

-- 기존 데이터 무결성 확인 (member_id 가 있어야 함)
SELECT COUNT(*) AS violated
FROM refresh_tokens
WHERE member_id IS NULL AND external_member_id IS NULL;
-- 기대: 0

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 외부인 토큰이 하나도 없어야 한다 (SELECT COUNT(*) FROM refresh_tokens WHERE external_member_id IS NOT NULL; → 0).
-- 외부인 토큰이 있으면 먼저 삭제한다.
--
--   ALTER TABLE refresh_tokens DROP CONSTRAINT chk_refresh_tokens_subject;
--   ALTER TABLE refresh_tokens DROP INDEX idx_rt_external_member_device;
--   ALTER TABLE refresh_tokens DROP INDEX idx_rt_external_member_id;
--   ALTER TABLE refresh_tokens DROP COLUMN external_member_id;
--   ALTER TABLE refresh_tokens MODIFY COLUMN member_id BIGINT NOT NULL;
