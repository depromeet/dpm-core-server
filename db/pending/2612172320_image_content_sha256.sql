-- =============================================================================
-- 2026-12-17 · 이미지 내용 해시 컬럼 추가 (#825)
-- =============================================================================
-- 목적: 결석 사유서 한 건에 같은 내용의 이미지가 다른 id 로 중복 첨부되는 것을 막기 위해
--       업로드 검증 단계에서 계산한 SHA-256(소문자 hex 64자)을 저장한다.
--       image_uploads 는 검증 → 복사 사이 값을 보관하고, images 는 완료 시 값을 넘겨받는다.
-- 선행: 없음
-- 후행: 없음. 기존 행은 NULL 로 둔다(저장소 원본을 다시 읽는 일괄 보정은 하지 않음).
--       NULL 해시 이미지는 내용 중복 판정에서 제외되고 id·소유자·다른 사유서 연결 검사만 받는다.
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포. NULL 허용 컬럼 추가라 구버전 앱도 그대로 동작한다.
--       롤백 시 앱만 되돌리면 되며 컬럼 삭제는 필요 없다.
-- =============================================================================

-- [1] images.content_sha256
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'images'
      AND COLUMN_NAME  = 'content_sha256'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE images ADD COLUMN content_sha256 VARCHAR(64) NULL',
    'SELECT ''images.content_sha256 already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- [2] image_uploads.content_sha256
START TRANSACTION;

SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'image_uploads'
      AND COLUMN_NAME  = 'content_sha256'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE image_uploads ADD COLUMN content_sha256 VARCHAR(64) NULL',
    'SELECT ''image_uploads.content_sha256 already exists'''
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('images', 'image_uploads')
  AND COLUMN_NAME = 'content_sha256'
ORDER BY TABLE_NAME;
-- 기대값: 2행, varchar / 64 / YES

SELECT
    (SELECT COUNT(*) FROM images WHERE content_sha256 IS NOT NULL)        AS images_with_hash,
    (SELECT COUNT(*) FROM image_uploads WHERE content_sha256 IS NOT NULL) AS uploads_with_hash;
-- 기대값: 적용 직후 0, 0 (기존 데이터는 보정하지 않음)

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 앱을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 앱 롤백만으로 충분하므로 보통은 실행하지 않는다.
-- =============================================================================
-- ALTER TABLE images DROP COLUMN content_sha256;
-- ALTER TABLE image_uploads DROP COLUMN content_sha256;
