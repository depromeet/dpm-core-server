-- =============================================================================
-- 2026-12-29 · 커피챗 토크 메뉴와 선택 기록 테이블 추가 (#865)
-- =============================================================================
-- 목적: 운영진이 기수마다 등록하는 토크 메뉴(coffee_chat_talk_menus)와, 일정이 확정된 커피챗에서
--       참여자가 고른 메뉴(coffee_chat_talk_menu_selections)를 저장한다.
--       이벤트 응모는 이 스크립트에 없다(정책이 정해진 뒤 따로 더한다).
-- 선행: 2612291500_create_coffee_chat_requests.sql 이후 (선택 기록이 신청 테이블을 외래키로 가리킨다)
-- 후행: 없음. 메뉴 문구는 넣지 않는다. 배포 뒤 운영진이 관리 API 로 기수의 세트를 등록한다.
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatTalkMenuEntity, CoffeeChatTalkMenuSelectionEntity 와 정확히 일치한다.
--       새 테이블 두 개만 더하므로 이 스크립트만 먼저 적용해도 이전 버전 애플리케이션이 그대로 동작한다.
--       [기수] cohort_id 는 cohorts.cohort_id 를 가리키는 논리 참조이며 물리 외래키는 걸지 않는다(레포 관례).
--         메뉴가 남아 있는 기수는 애플리케이션의 기수 삭제가 거절한다(참조 검사 대상에 이 테이블을 더했다).
--         약속의 메뉴는 조회 시점의 활성 기수가 아니라 신청이 만들어진 기수(coffee_chat_requests.cohort_id)의 세트다.
--       [세트와 자리] display_order 는 세트 안의 자리(1 부터)다. 값이 있으면 지금 세트에 올라와 있는 메뉴이고,
--         NULL 이면 세트에서 내려간 메뉴다. 유니크 (cohort_id, display_order) 는 NULL 끼리 겹치지 않으므로
--         한 기수의 한 자리에는 올라와 있는 메뉴가 하나뿐이고, 내려간 메뉴는 몇 개든 남는다.
--         한 세트의 개수(9)는 애플리케이션 상수 한 곳에만 둔다. DB 에는 개수 제약을 넣지 않는다.
--       [메뉴는 지우지 않는다] 애플리케이션은 메뉴 행을 지우지 않고 content 도 바꾸지 않는다.
--         세트를 바꾸면 문구가 글자 그대로 같은 메뉴는 그 행을 다시 쓰고, 고치거나 뺀 메뉴는 display_order 만 NULL 로 바꾼다.
--         그래서 선택 기록이 가리키는 메뉴와 그때의 문구가 항상 남는다. 내려간 메뉴의 선택 기록은 완료 수에 세지 않는다.
--         같은 문구인지는 애플리케이션이 읽어 온 값을 글자 그대로 비교한다(DB 콜레이션으로 비교하지 않는다).
--         content 에 유니크를 걸지 않는 것도 그래서다. utf8mb4_unicode_ci 는 대소문자·끝 공백을 같다고 보아 판정이 어긋난다.
--       [선택 기록] 고른 메뉴만 행으로 남긴다. 선택을 풀면 행을 지운다. (신청, 참여자, 메뉴) 유니크로
--         같은 선택이 두 건 생기지 않는다. 참여자마다 행이 따로라 상대의 선택과 섞이지 않는다.
--       [외래키] 두 외래키 모두 ON DELETE CASCADE 를 걸지 않는다(기본 동작 RESTRICT). 신청·회차 테이블과 같은 방식이다.
--         coffee_chat_talk_menu_selections.coffee_chat_request_id   → coffee_chat_requests.coffee_chat_request_id
--         coffee_chat_talk_menu_selections.coffee_chat_talk_menu_id → coffee_chat_talk_menus.coffee_chat_talk_menu_id
--         회원을 영구 삭제할 때는 애플리케이션이 그 회원이 보냈거나 받은 신청의 선택 기록 → 회차 → 신청 순서로 먼저 지운 뒤
--         회원 행을 지운다(두 참여자의 선택 기록을 함께 지운다). 이 정리가 빠진 채로 신청을 지우려 하면 외래키가 거절하므로
--         주인 없는 선택 기록이 남지 않는다. 메뉴 외래키는 선택 기록이 남은 메뉴를 손으로 지우는 실수를 막는다.
--         member_id 는 그 신청의 두 당사자 중 한 명이므로 회원 외래키를 따로 걸지 않는다(회차의 제안자·응답자와 같다).
--         신청이 남아 있는 동안에는 신청의 외래키 때문에 두 당사자의 회원 행이 지워지지 않는다.
--         선택을 넣는 트랜잭션은 두 당사자의 회원 행을 member_id 오름차순으로 먼저 잠그므로(FOR UPDATE)
--         외래키 검사와 영구 삭제가 서로 엇갈리지 않는다.
--       [시각] 모든 DATETIME(6) 은 다른 테이블과 같이 UTC 기준이다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.
--
-- 인덱스
--   uk_coffee_chat_talk_menus_cohort_order (cohort_id, display_order)
--     한 기수의 한 자리에 메뉴가 두 개 올라가지 못하게 한다. 기수의 지금 세트를 자리 순서로 읽는 데도 쓴다.
--   uk_coffee_chat_talk_menu_selections_request_member_menu (coffee_chat_request_id, member_id, coffee_chat_talk_menu_id)
--     같은 선택이 두 건 생기지 않게 한다. 참여자 한 명이 한 약속에서 고른 메뉴를 읽는 데도 쓰고,
--     회원 영구 삭제 때 신청 ID 로 선택 기록을 찾는 데도 쓴다. coffee_chat_request_id 외래키의 인덱스이기도 하다.
--   idx_coffee_chat_talk_menu_selections_menu (coffee_chat_talk_menu_id)
--     coffee_chat_talk_menu_id 외래키의 인덱스다.
--
-- PRECHECK (읽기 전용, 적용 전에 확인)
--   SELECT COUNT(*) FROM information_schema.TABLES
--   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'coffee_chat_requests';
--   기대값: 1. 0 이면 [2] 의 외래키가 가리킬 테이블이 없어 실패한다. 2612291500 스크립트를 먼저 적용한다.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_talk_menus 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_talk_menus (
    coffee_chat_talk_menu_id BIGINT       NOT NULL AUTO_INCREMENT,
    cohort_id                BIGINT       NOT NULL COMMENT 'cohorts.cohort_id (논리 참조). 메뉴가 속한 기수',
    content                  VARCHAR(100) NOT NULL COMMENT '메뉴 문구. 만든 뒤에는 바꾸지 않는다',
    display_order            INT          NULL     COMMENT '세트 안의 자리 (1부터). NULL 이면 세트에서 내려간 메뉴',
    created_at               DATETIME(6)  NOT NULL,
    updated_at               DATETIME(6)  NOT NULL,
    PRIMARY KEY (coffee_chat_talk_menu_id),
    CONSTRAINT uk_coffee_chat_talk_menus_cohort_order UNIQUE (cohort_id, display_order),
    CONSTRAINT chk_coffee_chat_talk_menus_order CHECK (display_order >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 토크 메뉴 (기수별, 행은 지우지 않고 세트에서 내리기만 한다)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] coffee_chat_talk_menu_selections 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_talk_menu_selections (
    coffee_chat_talk_menu_selection_id BIGINT      NOT NULL AUTO_INCREMENT,
    coffee_chat_request_id             BIGINT      NOT NULL COMMENT 'coffee_chat_requests.coffee_chat_request_id. 일정이 확정된 신청',
    member_id                          BIGINT      NOT NULL COMMENT '고른 참여자. 그 신청의 두 당사자 중 한 명',
    coffee_chat_talk_menu_id           BIGINT      NOT NULL COMMENT 'coffee_chat_talk_menus.coffee_chat_talk_menu_id',
    created_at                         DATETIME(6) NOT NULL COMMENT '고른 시각',
    PRIMARY KEY (coffee_chat_talk_menu_selection_id),
    CONSTRAINT uk_coffee_chat_talk_menu_selections_request_member_menu
        UNIQUE (coffee_chat_request_id, member_id, coffee_chat_talk_menu_id),
    INDEX idx_coffee_chat_talk_menu_selections_menu (coffee_chat_talk_menu_id),
    CONSTRAINT fk_coffee_chat_talk_menu_selections_request
        FOREIGN KEY (coffee_chat_request_id) REFERENCES coffee_chat_requests (coffee_chat_request_id),
    CONSTRAINT fk_coffee_chat_talk_menu_selections_menu
        FOREIGN KEY (coffee_chat_talk_menu_id) REFERENCES coffee_chat_talk_menus (coffee_chat_talk_menu_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 토크 메뉴 선택 기록 (약속·참여자·메뉴당 한 행, 고른 메뉴만 남는다)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')
ORDER BY TABLE_NAME;

-- 기대값: coffee_chat_talk_menu_selections, coffee_chat_talk_menus (2행)

SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 기대값: coffee_chat_talk_menu_selections 5개 컬럼(모두 NO),
--         coffee_chat_talk_menus 6개 컬럼(content varchar(100) NO, display_order int YES 만 NULL 허용)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: 각 테이블의 PRIMARY 와
--   idx_coffee_chat_talk_menu_selections_menu (coffee_chat_talk_menu_id, NON_UNIQUE=1)
--   uk_coffee_chat_talk_menu_selections_request_member_menu
--     (coffee_chat_request_id,member_id,coffee_chat_talk_menu_id, NON_UNIQUE=0)
--   uk_coffee_chat_talk_menus_cohort_order (cohort_id,display_order, NON_UNIQUE=0)

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')
ORDER BY rc.TABLE_NAME, rc.CONSTRAINT_NAME;

-- 기대값: 2행, DELETE_RULE 은 모두 CASCADE 가 아니다(NO ACTION 또는 RESTRICT)
--   coffee_chat_talk_menu_selections / fk_coffee_chat_talk_menu_selections_menu    / coffee_chat_talk_menu_id → coffee_chat_talk_menus.coffee_chat_talk_menu_id
--   coffee_chat_talk_menu_selections / fk_coffee_chat_talk_menu_selections_request / coffee_chat_request_id   → coffee_chat_requests.coffee_chat_request_id

SELECT tc.TABLE_NAME, tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME IN ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')
  AND tc.CONSTRAINT_TYPE = 'CHECK'
ORDER BY tc.TABLE_NAME, tc.CONSTRAINT_NAME;

-- 기대값: 1행, ENFORCED 는 YES
--   chk_coffee_chat_talk_menus_order : display_order >= 1

SELECT COUNT(*) AS selection_of_non_party
FROM coffee_chat_talk_menu_selections s
JOIN coffee_chat_requests r ON r.coffee_chat_request_id = s.coffee_chat_request_id
WHERE s.member_id NOT IN (r.requester_member_id, r.receiver_member_id);

-- 기대값: 0 (선택 기록의 참여자는 그 신청의 두 당사자 중 한 명이다)

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 애플리케이션을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 새 테이블 두 개만 더했으므로 애플리케이션만 이전 버전으로 되돌리면 되고, 아래 DDL 은 보통 실행하지 않는다.
-- 다만 선택 기록이 한 건이라도 남은 상태로 이전 버전 애플리케이션을 돌리면, 그 신청의 당사자를 영구 삭제할 때
-- 이전 버전은 선택 기록을 먼저 지우지 않아 신청 삭제가 외래키에 막힌다(영구 삭제가 실패하고 아무것도 지워지지 않는다).
-- 되돌리기 전에 확인한다(읽기 전용):
--   SELECT COUNT(*) FROM coffee_chat_talk_menu_selections;
--   1 이상이면 이전 버전에서 영구 삭제를 실행하기 전에 아래 DDL 로 테이블을 지우거나 이 변경을 포함한 버전으로 올린다.
-- 기수 삭제도 같다. 이전 버전의 기수 삭제는 참조 검사에서 coffee_chat_talk_menus 를 보지 않으므로, 애플리케이션만
-- 이전 버전으로 되돌리면 메뉴가 등록된 기수를 삭제할 수 있고 그 메뉴 행은 없는 기수를 가리킨 채 남는다.
-- 되돌리기 전에 확인한다(읽기 전용):
--   SELECT cohort_id, COUNT(*) FROM coffee_chat_talk_menus GROUP BY cohort_id;
--   행이 나오는 기수는 이 변경을 포함한 버전으로 복구할 때까지 삭제하지 않는다.
-- 테이블을 지우면 등록한 메뉴와 참여자의 선택 기록이 모두 사라진다. 자식(선택 기록)부터 지운다.
-- =============================================================================
-- DROP TABLE IF EXISTS coffee_chat_talk_menu_selections;
-- DROP TABLE IF EXISTS coffee_chat_talk_menus;
