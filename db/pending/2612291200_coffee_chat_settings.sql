-- =============================================================================
-- 2026-12-29 · 커피챗 열어두기 설정과 가능한 시간 테이블 추가 (#855)
-- =============================================================================
-- 목적: 회원이 기수마다 따로 쓰는 커피챗 열어두기 값(coffee_chat_settings)과
--       그 설정에 딸린 주간 가능한 시간 줄(coffee_chat_available_times)을 저장한다.
--       가능한 시간 한 행은 설정 화면의 한 줄(요일 여러 개 + 시작 시각 + 끝 시각 + 선택 메모)이다.
-- 선행: members 테이블(외래키 참조 대상)이 있어야 한다. 다른 pending 스크립트와는 순서 의존이 없다.
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatSettingEntity, CoffeeChatAvailableTimeEntity 와 정확히 일치한다.
--       [기수 단위] 설정은 (member_id, cohort_id) 당 한 행이다. 새 기수에서는 행이 없는 상태(닫힘·빈 목록)에서 시작하고
--       이전 기수 행은 지우지 않는다. cohort_id 는 cohorts.cohort_id 를 가리키는 논리 참조이며 물리 외래키는 걸지 않는다.
--       [외래키] 두 테이블은 회원에게 완전히 딸린 데이터라 회원 행이 영구 삭제되면 함께 지운다.
--         coffee_chat_settings.member_id → members.member_id ON DELETE CASCADE
--         coffee_chat_available_times.coffee_chat_setting_id → coffee_chat_settings.coffee_chat_setting_id ON DELETE CASCADE
--       애플리케이션은 이 두 테이블을 따로 지우지 않는다. 외래키가 빠진 채 배포하면 영구 삭제 뒤에 행이 남는다.
--       설정 행을 넣는 트랜잭션은 부모 회원 행을 먼저 잠그므로(FOR UPDATE) 외래키 검사와 영구 삭제가 서로 엇갈리지 않는다.
--       [요일] 비트로 모아 저장한다: MONDAY=1, TUESDAY=2, WEDNESDAY=4, THURSDAY=8, FRIDAY=16, SATURDAY=32, SUNDAY=64.
--       [시각] KST 벽시계 기준 자정부터의 분(0, 30, 60 …)이며 구간은 [start_minute, end_minute) 이다.
--       끝 시각만 1440(24:00)까지 쓸 수 있다. 24:00 에 시작하는 줄과 자정을 넘는 구간은 CHECK 가 거절한다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_settings 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_settings (
    coffee_chat_setting_id BIGINT      NOT NULL AUTO_INCREMENT,
    member_id              BIGINT      NOT NULL COMMENT 'members.member_id',
    cohort_id              BIGINT      NOT NULL COMMENT 'cohorts.cohort_id (논리 참조)',
    is_open                BIT(1)      NOT NULL COMMENT '커피챗 열어두기. 가능한 시간이 한 줄도 없으면 0',
    created_at             DATETIME(6) NOT NULL,
    updated_at             DATETIME(6) NOT NULL,
    PRIMARY KEY (coffee_chat_setting_id),
    CONSTRAINT uk_coffee_chat_settings_member_cohort UNIQUE (member_id, cohort_id),
    CONSTRAINT fk_coffee_chat_settings_member
        FOREIGN KEY (member_id) REFERENCES members (member_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 수신 설정 (회원·기수당 1행)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] coffee_chat_available_times 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_available_times (
    coffee_chat_available_time_id BIGINT       NOT NULL AUTO_INCREMENT,
    coffee_chat_setting_id        BIGINT       NOT NULL COMMENT 'coffee_chat_settings.coffee_chat_setting_id',
    sort_order                    INT          NOT NULL COMMENT '화면에 보이는 줄 순서 (0부터)',
    days_of_week_mask             INT          NOT NULL COMMENT '요일 비트 합. MONDAY=1 … SUNDAY=64',
    start_minute                  INT          NOT NULL COMMENT '시작 시각. KST 자정부터의 분 (0 ~ 1410)',
    end_minute                    INT          NOT NULL COMMENT '끝 시각(포함하지 않음). KST 자정부터의 분 (30 ~ 1440)',
    memo                          VARCHAR(255) NULL     COMMENT '선택 메모',
    created_at                    DATETIME(6)  NOT NULL,
    PRIMARY KEY (coffee_chat_available_time_id),
    INDEX idx_coffee_chat_available_times_setting (coffee_chat_setting_id, sort_order),
    CONSTRAINT fk_coffee_chat_available_times_setting
        FOREIGN KEY (coffee_chat_setting_id) REFERENCES coffee_chat_settings (coffee_chat_setting_id) ON DELETE CASCADE,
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

-- 기대값: coffee_chat_settings 6개 컬럼(cohort_id bigint NO, is_open bit(1) NO),
--         coffee_chat_available_times 8개 컬럼(coffee_chat_setting_id bigint NO, memo varchar(255) YES). member_id 컬럼은 설정 테이블에만 있다.

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_settings', 'coffee_chat_available_times')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: uk_coffee_chat_settings_member_cohort(member_id,cohort_id, NON_UNIQUE=0),
--         idx_coffee_chat_available_times_setting(coffee_chat_setting_id,sort_order, NON_UNIQUE=1), 각 테이블의 PRIMARY

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('coffee_chat_settings', 'coffee_chat_available_times')
ORDER BY rc.TABLE_NAME;

-- 기대값: 2행, DELETE_RULE 은 모두 CASCADE
--   coffee_chat_available_times / fk_coffee_chat_available_times_setting / coffee_chat_setting_id → coffee_chat_settings.coffee_chat_setting_id
--   coffee_chat_settings        / fk_coffee_chat_settings_member         / member_id              → members.member_id

SELECT tc.TABLE_NAME, tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME = 'coffee_chat_available_times'
  AND tc.CONSTRAINT_TYPE = 'CHECK'
ORDER BY tc.CONSTRAINT_NAME;

-- 기대값: 2행, ENFORCED 는 모두 YES
--   chk_coffee_chat_available_times_days  : days_of_week_mask 가 1 ~ 127
--   chk_coffee_chat_available_times_range : start_minute >= 0, end_minute <= 1440, start_minute < end_minute, 둘 다 30 의 배수

SELECT COUNT(*) AS open_without_available_time
FROM coffee_chat_settings s
WHERE s.is_open = b'1'
  AND NOT EXISTS (
      SELECT 1 FROM coffee_chat_available_times t WHERE t.coffee_chat_setting_id = s.coffee_chat_setting_id
  );

-- 기대값: 0
