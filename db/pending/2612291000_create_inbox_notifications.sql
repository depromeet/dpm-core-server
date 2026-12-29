-- =============================================================================
-- 2026-12-29 · inbox_notifications 테이블 생성 (#852)
-- =============================================================================
-- 목적: 커피챗·모임 통합 알림함. 수신자마다 알림 한 건을 한 행으로 저장한다.
-- 선행: 없음
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션
-- 주의: ddl-auto=validate → 이 SQL 적용 후 앱 배포
--
-- 인덱스
--   uk_inbox_notifications_recipient_area_dedup (recipient_member_id, area, dedup_key)
--     같은 사건을 다시 기록해도 수신자별 한 건만 남긴다.
--     기록은 INSERT ... ON DUPLICATE KEY UPDATE 로 하므로 이 제약이 없으면 중복이 쌓인다.
--     영역(area)을 포함해 커피챗과 모임이 같은 모양의 키를 써도 서로의 알림을 막지 않는다.
--   idx_inbox_notifications_recipient_area_occurred (recipient_member_id, area, occurred_at)
--     목록: 수신자·탭으로 좁힌 뒤 occurred_at DESC, inbox_notification_id DESC 로 읽는다.
--           InnoDB 보조 인덱스 끝에 PK 가 붙어 있어 같은 시각의 ID 순서까지 인덱스 순서로 해결된다.
--     미읽음: 영역마다 EXISTS 로 물어 같은 인덱스에서 최근 30일 행만 범위로 읽고 read_at IS NULL 을 확인한다.
--     분류(category) 필터는 수신자·탭의 30일치 안에서 걸러도 행 수가 적어 별도 인덱스를 두지 않는다.
--
-- dedup_key 는 테이블 기본 콜레이션으로 비교해 대소문자를 구분하지 않는다.
-- 애플리케이션이 소문자·숫자와 : _ . - 만 허용하므로 대소문자만 다른 키는 저장되지 않는다.
-- 컬럼 타입·이름은 InboxNotificationEntity 와 정확히 일치한다.
-- 물리 FK 는 걸지 않는다. recipient_member_id 는 members.member_id 논리 참조이고
-- 회원을 완전히 삭제할 때 애플리케이션이 이 테이블의 행도 함께 지운다.
-- =============================================================================

-- [1] 테이블 생성
START TRANSACTION;

CREATE TABLE IF NOT EXISTS inbox_notifications (
    inbox_notification_id BIGINT        NOT NULL AUTO_INCREMENT,
    recipient_member_id   BIGINT        NOT NULL,
    area                  VARCHAR(30)   NOT NULL,
    type                  VARCHAR(50)   NOT NULL,
    category              VARCHAR(20)   NOT NULL,
    target_type           VARCHAR(50)   NOT NULL,
    target_id             BIGINT        NOT NULL,
    title                 VARCHAR(100)  NOT NULL,
    body                  VARCHAR(500)  NOT NULL,
    payload               VARCHAR(2000) NULL,
    dedup_key             VARCHAR(150)  NOT NULL,
    push_requested        BIT(1)        NOT NULL,
    occurred_at           DATETIME(6)   NOT NULL,
    read_at               DATETIME(6)   NULL,
    created_at            DATETIME(6)   NOT NULL,
    PRIMARY KEY (inbox_notification_id),
    CONSTRAINT uk_inbox_notifications_recipient_area_dedup UNIQUE (recipient_member_id, area, dedup_key),
    INDEX idx_inbox_notifications_recipient_area_occurred (recipient_member_id, area, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT COUNT(*) AS table_count
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'inbox_notifications';

-- 기대값: 1

SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'inbox_notifications'
ORDER BY ORDINAL_POSITION;

-- 기대값(15행):
--   inbox_notification_id bigint NO / recipient_member_id bigint NO / area varchar(30) NO
--   type varchar(50) NO / category varchar(20) NO / target_type varchar(50) NO / target_id bigint NO
--   title varchar(100) NO / body varchar(500) NO / payload varchar(2000) YES / dedup_key varchar(150) NO
--   push_requested bit(1) NO / occurred_at datetime(6) NO / read_at datetime(6) YES / created_at datetime(6) NO

SELECT INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME   = 'inbox_notifications'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;

-- 기대값(3행):
--   PRIMARY                                          0  inbox_notification_id
--   idx_inbox_notifications_recipient_area_occurred  1  recipient_member_id,area,occurred_at
--   uk_inbox_notifications_recipient_area_dedup      0  recipient_member_id,area,dedup_key

-- 롤백이 필요하면(앱을 이전 버전으로 되돌린 뒤):
--   DROP TABLE IF EXISTS inbox_notifications;
