-- =============================================================================
-- 2026-12-29 · 커피챗 후기와 후기 키워드 테이블 추가 (#863)
-- =============================================================================
-- 목적: 일정이 확정된 커피챗에서 참여자가 상대에 대해 남긴 후기 또는 노쇼 접수(coffee_chat_reviews)와,
--       만난 후기에서 고른 키워드(coffee_chat_review_keywords)를 저장한다.
--       후기 알림, 명함 통계·요약, 노쇼 후속 처리는 이 스크립트에 없다(정책이 정해진 뒤 따로 더한다).
-- 선행: 2612291500_create_coffee_chat_requests.sql (후기가 신청 테이블을 외래키로 가리킨다),
--       2612291600_coffee_chat_request_responses.sql (VERIFY 가 확정된 약속 일시 confirmed_start_at 을 읽는다) 이후
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatReviewEntity, CoffeeChatReviewKeywordEntity 와 정확히 일치한다.
--       새 테이블 두 개만 더하므로 이 스크립트만 먼저 적용해도 이전 버전 애플리케이션이 그대로 동작한다.
--       [한 건] 후기는 신청과 작성자마다 한 건이다. 유니크 (coffee_chat_request_id, writer_member_id) 가
--         동시 요청과 재전송에서도 두 번째 행을 막는다. 애플리케이션은 후기를 고치거나 지우지 않는다(UPDATE 가 없다).
--         후기의 대상은 그 신청의 상대다. 신청의 두 당사자는 바뀌지 않으므로 대상 컬럼을 따로 두지 않는다.
--       [종류] review_type 은 문자열이다. 지금 쓰는 값은 MET(만남), NO_SHOW(상대가 오지 않음).
--         후속 작업에서 값이 늘어날 수 있어 CHECK 로 묶지 않는다.
--         노쇼 접수는 접수만 한다. 이 행이 있다고 상대의 지표를 바꾸거나 제재하지 않는다(후속 정책 보류).
--       [내용] comment_text(한 줄 후기)는 만난 후기에서만 선택으로 받는다(최대 300자, 유니코드 코드포인트 기준).
--         노쇼 접수에는 한 줄 후기와 키워드가 없다. 한 줄 후기는 CHECK 로, 키워드는 애플리케이션이 막는다.
--       [키워드] 만난 후기에서 고른 키워드를 한 행씩 둔다. 지금 쓰는 값은 NEW_PERSPECTIVE, WELL_PREPARED,
--         COMFORTABLE, CLEAR_EXPLANATION, INDUSTRY_INSIGHT. 키워드 구성이 바뀔 수 있어 CHECK 로 묶지 않는다.
--         유니크 (coffee_chat_review_id, keyword) 로 한 후기에 같은 키워드가 두 번 들어가지 않는다.
--       [외래키] 두 외래키 모두 ON DELETE CASCADE 를 걸지 않는다(기본 동작 RESTRICT). 신청·회차 테이블과 같은 방식이다.
--         coffee_chat_reviews.coffee_chat_request_id        → coffee_chat_requests.coffee_chat_request_id
--         coffee_chat_review_keywords.coffee_chat_review_id → coffee_chat_reviews.coffee_chat_review_id
--         회원을 영구 삭제할 때는 애플리케이션이 그 회원이 보냈거나 받은 신청의 후기 키워드 → 후기 → 신청 순서로 먼저 지운 뒤
--         회원 행을 지운다(두 참여자의 후기를 함께 지운다). 이 정리가 빠진 채로 신청을 지우려 하면 외래키가 거절하므로
--         지워진 신청을 가리키는 후기가 남지 않는다.
--         writer_member_id 는 그 신청의 두 당사자 중 한 명이므로 회원 외래키를 따로 걸지 않는다(회차의 제안자·응답자와 같다).
--         신청이 남아 있는 동안에는 신청의 외래키 때문에 두 당사자의 회원 행이 지워지지 않는다.
--         후기를 넣는 트랜잭션은 두 당사자의 회원 행을 member_id 오름차순으로 먼저 잠그므로(FOR UPDATE)
--         외래키 검사와 영구 삭제가 서로 엇갈리지 않는다.
--       [QA 계정] writer_is_test_account 는 작성할 때 작성자의 가입 이메일이 QA 계정(@dpm.test)이었는지다.
--         QA 계정의 후기를 작성자 수·키워드 통계에서 빼는 데 쓴다. 탈퇴하면 members.signup_email 이 익명 주소로 바뀌어
--         나중에는 알 수 없으므로 작성할 때 남긴다. 이메일 원문은 저장하지 않는다.
--         기본값을 두지 않아, 값을 정하지 않은 INSERT 는 일반 회원의 후기로 저장되지 않고 실패한다.
--       [개인정보] review_type, comment_text, 키워드는 작성자만 다시 볼 수 있는 값이다. 상대에게 언제 공개할지는
--         정해지지 않았고, 작성 여부와 작성 시각도 상대에게 알려 주지 않는다. 알림과 로그에는 남기지 않는다.
--       [시각] 모든 DATETIME(6) 은 다른 테이블과 같이 UTC 기준이다. created_at 이 작성 시각이다.
--         작성 가능 기간(약속 다음 날 00:00 KST 부터 KST 달력으로 이틀)은 애플리케이션이 신청의 confirmed_start_at 으로 계산한다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.
--
-- 인덱스
--   uk_coffee_chat_reviews_request_writer (coffee_chat_request_id, writer_member_id)
--     한 신청에 같은 작성자의 후기가 두 건 생기지 않게 한다. 약속 한 건의 후기를 읽는 데도 쓰고,
--     회원 영구 삭제 때 신청 ID 로 후기를 찾는 데도 쓴다. coffee_chat_request_id 외래키의 인덱스이기도 하다.
--   uk_coffee_chat_review_keywords_review_keyword (coffee_chat_review_id, keyword)
--     한 후기에 같은 키워드가 두 번 들어가지 않게 한다. 후기의 키워드를 읽는 데도 쓴다.
--     coffee_chat_review_id 외래키의 인덱스이기도 하다.
--
-- PRECHECK (읽기 전용, 적용 전에 확인)
--   SELECT COUNT(*) FROM information_schema.TABLES
--   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'coffee_chat_requests';
--   기대값: 1. 0 이면 [1] 의 외래키가 가리킬 테이블이 없어 실패한다. 2612291500 스크립트를 먼저 적용한다.
--   SELECT COUNT(*) FROM information_schema.COLUMNS
--   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'coffee_chat_requests' AND COLUMN_NAME = 'confirmed_start_at';
--   기대값: 1. 0 이면 테이블은 만들어지지만 VERIFY 가 실패한다. 2612291600 스크립트를 먼저 적용한다.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_reviews 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_reviews (
    coffee_chat_review_id  BIGINT       NOT NULL AUTO_INCREMENT,
    coffee_chat_request_id BIGINT       NOT NULL COMMENT 'coffee_chat_requests.coffee_chat_request_id. 일정이 확정된 신청',
    writer_member_id       BIGINT       NOT NULL COMMENT '작성자. 그 신청의 두 당사자 중 한 명',
    writer_is_test_account BIT(1)       NOT NULL COMMENT '작성할 때 작성자가 QA 계정이었는지. 통계 제외용',
    review_type            VARCHAR(20)  NOT NULL COMMENT 'MET, NO_SHOW',
    comment_text           VARCHAR(300) NULL     COMMENT '한 줄 후기. 만난 후기에서만 선택으로 받는다',
    created_at             DATETIME(6)  NOT NULL COMMENT '작성 시각',
    PRIMARY KEY (coffee_chat_review_id),
    CONSTRAINT uk_coffee_chat_reviews_request_writer UNIQUE (coffee_chat_request_id, writer_member_id),
    CONSTRAINT fk_coffee_chat_reviews_request
        FOREIGN KEY (coffee_chat_request_id) REFERENCES coffee_chat_requests (coffee_chat_request_id),
    CONSTRAINT chk_coffee_chat_reviews_no_show_comment CHECK (review_type <> 'NO_SHOW' OR comment_text IS NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 후기·노쇼 접수 (신청·작성자당 한 행, 고치지 않는다)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] coffee_chat_review_keywords 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_review_keywords (
    coffee_chat_review_keyword_id BIGINT      NOT NULL AUTO_INCREMENT,
    coffee_chat_review_id         BIGINT      NOT NULL COMMENT 'coffee_chat_reviews.coffee_chat_review_id',
    keyword                       VARCHAR(30) NOT NULL COMMENT '고른 키워드 코드값',
    PRIMARY KEY (coffee_chat_review_keyword_id),
    CONSTRAINT uk_coffee_chat_review_keywords_review_keyword UNIQUE (coffee_chat_review_id, keyword),
    CONSTRAINT fk_coffee_chat_review_keywords_review
        FOREIGN KEY (coffee_chat_review_id) REFERENCES coffee_chat_reviews (coffee_chat_review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 후기에서 고른 키워드 (후기·키워드당 한 행)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_reviews', 'coffee_chat_review_keywords')
ORDER BY TABLE_NAME;

-- 기대값: coffee_chat_review_keywords, coffee_chat_reviews (2행)

SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_reviews', 'coffee_chat_review_keywords')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 기대값: coffee_chat_review_keywords 3개 컬럼(keyword varchar(30) NO, 모두 NO),
--         coffee_chat_reviews 7개 컬럼(writer_is_test_account bit(1) NO, review_type varchar(20) NO,
--         comment_text varchar(300) YES 만 NULL 허용)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_reviews', 'coffee_chat_review_keywords')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: 각 테이블의 PRIMARY 와
--   uk_coffee_chat_review_keywords_review_keyword (coffee_chat_review_id,keyword, NON_UNIQUE=0)
--   uk_coffee_chat_reviews_request_writer (coffee_chat_request_id,writer_member_id, NON_UNIQUE=0)

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('coffee_chat_reviews', 'coffee_chat_review_keywords')
ORDER BY rc.TABLE_NAME, rc.CONSTRAINT_NAME;

-- 기대값: 2행, DELETE_RULE 은 모두 CASCADE 가 아니다(NO ACTION 또는 RESTRICT)
--   coffee_chat_review_keywords / fk_coffee_chat_review_keywords_review / coffee_chat_review_id  → coffee_chat_reviews.coffee_chat_review_id
--   coffee_chat_reviews         / fk_coffee_chat_reviews_request        / coffee_chat_request_id → coffee_chat_requests.coffee_chat_request_id

SELECT tc.TABLE_NAME, tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME IN ('coffee_chat_reviews', 'coffee_chat_review_keywords')
  AND tc.CONSTRAINT_TYPE = 'CHECK'
ORDER BY tc.TABLE_NAME, tc.CONSTRAINT_NAME;

-- 기대값: 1행, ENFORCED 는 YES
--   chk_coffee_chat_reviews_no_show_comment : review_type <> 'NO_SHOW' OR comment_text IS NULL

SELECT COUNT(*) AS review_of_non_party_or_unconfirmed
FROM coffee_chat_reviews v
JOIN coffee_chat_requests r ON r.coffee_chat_request_id = v.coffee_chat_request_id
WHERE v.writer_member_id NOT IN (r.requester_member_id, r.receiver_member_id)
   OR r.status <> 'CONFIRMED'
   OR r.confirmed_start_at IS NULL;

-- 기대값: 0 (후기의 작성자는 그 신청의 두 당사자 중 한 명이고, 후기가 있는 신청은 확정 상태이며 확정된 약속 일시가 있다)

SELECT COUNT(*) AS no_show_with_keyword
FROM coffee_chat_review_keywords k
JOIN coffee_chat_reviews v ON v.coffee_chat_review_id = k.coffee_chat_review_id
WHERE v.review_type = 'NO_SHOW';

-- 기대값: 0 (노쇼 접수에는 키워드가 없다)

-- =============================================================================
-- ROLLBACK (필요할 때만, 수동) — 애플리케이션을 이전 버전으로 되돌린 뒤에만 실행한다.
-- 새 테이블 두 개만 더했으므로 애플리케이션만 이전 버전으로 되돌리면 되고, 아래 DDL 은 보통 실행하지 않는다.
-- 다만 후기가 한 건이라도 남은 상태로 이전 버전 애플리케이션을 돌리면, 그 신청의 당사자를 영구 삭제할 때
-- 이전 버전은 후기를 먼저 지우지 않아 신청 삭제가 외래키에 막힌다(영구 삭제가 실패하고 아무것도 지워지지 않는다).
-- 되돌리기 전에 확인한다(읽기 전용):
--   SELECT COUNT(*) FROM coffee_chat_reviews;
--   1 이상이면 이전 버전에서 영구 삭제를 실행하기 전에 아래 DDL 로 테이블을 지우거나 이 변경을 포함한 버전으로 올린다.
-- 테이블을 지우면 참여자가 남긴 후기와 노쇼 접수가 모두 사라진다. 자식(키워드)부터 지운다.
-- =============================================================================
-- DROP TABLE IF EXISTS coffee_chat_review_keywords;
-- DROP TABLE IF EXISTS coffee_chat_reviews;
