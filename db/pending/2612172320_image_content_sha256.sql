-- =============================================================================
-- 2026-12-17 · 이미지 내용 해시 컬럼 추가 (#825)
-- =============================================================================
-- 목적: 결석 사유서 한 건에 같은 내용의 이미지가 다른 id 로 중복 첨부되는 것을 막기 위해
--       업로드 검증 단계에서 계산한 SHA-256(소문자 hex 64자)을 저장한다.
--       image_uploads 는 검증 → 복사 사이 값을 보관하고, images 는 완료 시 값을 넘겨받는다.
-- 선행: 없음
-- 후행: 없음. 기존 행은 NULL 로 둔다(저장소 원본을 다시 읽는 일괄 보정은 하지 않음).
--       NULL 해시 이미지는 내용 중복 판정에서 제외되고 id·소유자·다른 사유서 연결 검사만 받는다.
--       배포 시점에 구버전 앱이 이미 복사 단계로 넘긴 업로드도 해시 없이(NULL) 완료된다.
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포. NULL 허용 컬럼 추가라 구버전 앱도 그대로 동작한다.
--       롤백 시 앱만 되돌리면 되며 컬럼 삭제는 필요 없다.
--       - 단, 이전 버전 앱은 증빙 필수·내용 중복 검사를 하지 않는다. 롤백 기간에 증빙 없이 저장되거나
--         같은 내용의 이미지가 중복 첨부된 사유서가 생길 수 있고, 운영진 심사는 증빙을 다시 검사하지 않는다.
--         재배포 전 아래 ROLLBACK CHECK 로 찾아 운영진이 확인한다(일괄 수정·삭제하지 않음).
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
-- ROLLBACK CHECK (읽기 전용 — 앱 롤백 후 재배포 전에만 확인)
-- =============================================================================
-- @rollback_started_at: 앱을 이전 버전으로 되돌린 시각(UTC)
-- SET @rollback_started_at = '2026-12-31 00:00:00';
--
-- [1] 롤백 기간에 제출·수정됐는데 증빙이 없는 사유서
-- SELECT r.absence_reason_id, r.session_id, r.member_id, r.status, r.updated_at
-- FROM absence_reasons r
-- LEFT JOIN absence_reason_images ri ON ri.absence_reason_id = r.absence_reason_id
-- WHERE COALESCE(r.updated_at, r.created_at) >= @rollback_started_at
--   AND ri.absence_reason_image_id IS NULL;
-- 기대값: 0행. 있으면 승인 전에 운영진이 증빙을 요청하거나 반려한다.
-- 증빙 필수화 전에 제출돼 롤백 기간에 심사만 된 사유서도 updated_at 이 바뀌어 함께 나올 수 있다(status 로 구분).
--
-- [2] 한 사유서에 같은 내용(해시)의 이미지가 두 장 이상 붙은 경우
-- SELECT ri.absence_reason_id, i.content_sha256, COUNT(*) AS duplicated
-- FROM absence_reason_images ri
-- JOIN images i ON i.image_id = ri.image_id
-- WHERE i.content_sha256 IS NOT NULL
-- GROUP BY ri.absence_reason_id, i.content_sha256
-- HAVING COUNT(*) > 1;
-- 기대값: 0행. 있으면 디퍼가 같은 첨부 목록(imageIds)으로 수정할 때 중복으로 거절되므로(imageIds 생략은 통과)
-- 운영진이 확인 후 안내한다.

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 앱을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 앱 롤백만으로 충분하므로 보통은 실행하지 않는다.
-- =============================================================================
-- ALTER TABLE images DROP COLUMN content_sha256;
-- ALTER TABLE image_uploads DROP COLUMN content_sha256;
