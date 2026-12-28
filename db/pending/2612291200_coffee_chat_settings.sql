-- =============================================================================
-- 2026-12-29 · 커피챗 열어두기 설정과 가능한 시간 테이블 추가 (#855)
-- =============================================================================
-- 목적: 회원별 커피챗 열어두기 값(coffee_chat_settings)과 주간 가능한 시간 줄(coffee_chat_available_times)을 저장한다.
--       가능한 시간 한 행은 설정 화면의 한 줄(요일 여러 개 + 시작 시각 + 끝 시각 + 선택 메모)이다.
-- 선행: 없음
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatSettingEntity, CoffeeChatAvailableTimeEntity 와 정확히 일치한다.
--       물리 FK 는 두지 않는다(레포 관례). 회원 영구 삭제 시 두 테이블의 행은 애플리케이션이 함께 지운다.
--       요일은 비트로 모아 저장한다: MONDAY=1, TUESDAY=2, WEDNESDAY=4, THURSDAY=8, FRIDAY=16, SATURDAY=32, SUNDAY=64.
--       시각은 KST 벽시계 기준 자정부터의 분(0, 30, 60 …)이며 구간은 [start_minute, end_minute) 이다.
--       end_minute 의 CHECK 상한(1440)은 컬럼이 담을 수 있는 범위일 뿐이다. 애플리케이션은 현재 같은 날 안(23:30 이하)만 받는다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_settings 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_settings (
    coffee_chat_setting_id BIGINT      NOT NULL AUTO_INCREMENT,
    member_id              BIGINT      NOT NULL COMMENT 'members.member_id',
    is_open                BIT(1)      NOT NULL COMMENT '커피챗 열어두기. 가능한 시간이 한 줄도 없으면 0',
    created_at             DATETIME(6) NOT NULL,
    updated_at             DATETIME(6) NOT NULL,
    PRIMARY KEY (coffee_chat_setting_id),
    CONSTRAINT uk_coffee_chat_settings_member UNIQUE (member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 수신 설정 (회원 1인 1행)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] coffee_chat_available_times 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_available_times (
    coffee_chat_available_time_id BIGINT       NOT NULL AUTO_INCREMENT,
    member_id                     BIGINT       NOT NULL COMMENT 'members.member_id',
    sort_order                    INT          NOT NULL COMMENT '화면에 보이는 줄 순서 (0부터)',
    days_of_week_mask             INT          NOT NULL COMMENT '요일 비트 합. MONDAY=1 … SUNDAY=64',
    start_minute                  INT          NOT NULL COMMENT '시작 시각. KST 자정부터의 분',
    end_minute                    INT          NOT NULL COMMENT '끝 시각(포함하지 않음). KST 자정부터의 분',
    memo                          VARCHAR(255) NULL     COMMENT '선택 메모',
    created_at                    DATETIME(6)  NOT NULL,
    PRIMARY KEY (coffee_chat_available_time_id),
    INDEX idx_coffee_chat_available_times_member (member_id, sort_order),
    CONSTRAINT chk_coffee_chat_available_times_days CHECK (days_of_week_mask BETWEEN 1 AND 127),
    CONSTRAINT chk_coffee_chat_available_times_range CHECK (
        start_minute >= 0
        AND end_minute <= 1440
        AND start_minute < end_minute
        AND start_minute % 30 = 0
        AND end_minute % 30 = 0
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 주간 가능한 시간 (설정 화면 한 줄 = 한 행)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_settings', 'coffee_chat_available_times')
ORDER BY TABLE_NAME;

-- 기대값: coffee_chat_available_times, coffee_chat_settings (2행)

SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_settings', 'coffee_chat_available_times')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 기대값: coffee_chat_settings 5개 컬럼(is_open bit(1) NO), coffee_chat_available_times 8개 컬럼(memo varchar(255) YES)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_settings', 'coffee_chat_available_times')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: uk_coffee_chat_settings_member(member_id, NON_UNIQUE=0),
--         idx_coffee_chat_available_times_member(member_id,sort_order, NON_UNIQUE=1), 각 테이블의 PRIMARY

SELECT COUNT(*) AS open_without_available_time
FROM coffee_chat_settings s
WHERE s.is_open = b'1'
  AND NOT EXISTS (
      SELECT 1 FROM coffee_chat_available_times t WHERE t.member_id = s.member_id
  );

-- 기대값: 0
