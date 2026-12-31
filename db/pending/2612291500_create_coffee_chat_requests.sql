-- =============================================================================
-- 2026-12-29 · 커피챗 신청과 일정 제안 회차 테이블 추가 (#858)
-- =============================================================================
-- 목적: 커피챗 신청 한 건(coffee_chat_requests)과 그 신청 안에서 오간 일정 제안 회차
--       (coffee_chat_request_rounds)를 저장한다. 최초 신청이 1회차이고, 상대가 다른 일정을
--       되제안하면 회차가 한 행씩 늘어난다(되제안은 후속 작업).
-- 선행: members 테이블(외래키 참조 대상)이 있어야 한다. 다른 pending 스크립트와는 순서 의존이 없다.
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       컬럼 타입·이름은 CoffeeChatRequestEntity, CoffeeChatRequestRoundEntity 와 정확히 일치한다.
--       [기수] cohort_id 는 신청이 만들어진 기수를 남기는 값이다. cohorts.cohort_id 를 가리키는 논리 참조이며
--         물리 외래키는 걸지 않는다. 신청이 남아 있는 기수는 애플리케이션의 기수 삭제가 거절한다.
--         대기 한도·중복·재신청 제한은 기수로 나누지 않고 회원 기준으로 따진다. 이전 기수에 보낸 신청도
--         응답 기한이 남은 대기 신청이면 한도에 들어가고, 거절·만료된 지 7일이 지나지 않았으면 재신청 제한이 걸린다.
--         그래서 신청 가능 여부 판정용 인덱스에는 cohort_id 를 넣지 않는다.
--       [외래키] 두 테이블의 외래키에는 ON DELETE CASCADE 를 걸지 않는다(기본 동작 RESTRICT).
--         coffee_chat_requests.requester_member_id → members.member_id
--         coffee_chat_requests.receiver_member_id  → members.member_id
--         coffee_chat_request_rounds.coffee_chat_request_id → coffee_chat_requests.coffee_chat_request_id
--         신청에는 두 회원의 기록이 함께 들어 있어 한쪽 회원 행이 지워진다고 DB 가 알아서 지우게 두지 않는다.
--         회원을 영구 삭제할 때는 애플리케이션이 그 회원이 보냈거나 받은 신청의 회차 → 신청 순서로 먼저 지운 뒤
--         회원 행을 지운다. 이 정리가 빠진 채로 회원 행을 지우려 하면 외래키가 거절하므로 주인 없는 신청이 남지 않는다.
--         회차의 proposer_member_id, responder_member_id 는 그 신청의 두 당사자이므로 회원 외래키를 따로 걸지 않는다.
--         신청을 넣는 트랜잭션은 두 회원 행을 member_id 오름차순으로 먼저 잠그므로(FOR UPDATE)
--         외래키 검사와 영구 삭제가 서로 엇갈리지 않는다.
--       [상태] status 는 문자열이다. 지금 쓰는 값은 PENDING(응답 대기), CONFIRMED(확정), REJECTED(거절), EXPIRED(만료).
--         후속 작업에서 값이 늘어날 수 있어 CHECK 로 묶지 않는다.
--         status_changed_at 은 지금 상태가 된 시각이다. 거절 뒤 재신청 제한(7일)은 이 시각부터 센다.
--         만료 뒤 재신청 제한은 response_due_at 부터 센다.
--       [현재 회차] current_round_no, response_due_at 은 지금 응답을 기다리는 회차의 번호와 응답 기한이다.
--         회차 테이블의 같은 회차 값과 항상 같아야 하며, 회차가 늘 때 같은 트랜잭션에서 함께 바꾼다.
--         응답 기한이 지난 PENDING 신청은 상태를 바꾸는 배치가 돌기 전이라도 애플리케이션이 만료로 다룬다.
--       [요청 키] request_key 는 같은 신청을 다시 보냈을 때 한 건만 만들기 위한 값(UUID 소문자 표기)이다.
--         신청자 한 명 안에서만 유일하다. 키 없이 만든 신청은 NULL 이며 유니크 제약에 걸리지 않는다.
--       [QA 계정] requester_is_test_account 는 신청할 때 신청자의 가입 이메일이 QA 계정(@dpm.test)이었는지다.
--         QA 계정의 신청을 응답률·평균 응답 시간에서 빼는 데 쓴다. 탈퇴하면 members.signup_email 이 익명 주소로 바뀌어
--         나중에는 알 수 없으므로 신청할 때 남기고 바꾸지 않는다. 이메일 원문은 저장하지 않는다.
--         기본값을 두지 않아, 값을 정하지 않은 INSERT 는 일반 회원의 신청으로 저장되지 않고 실패한다.
--       [개인정보] story(이야기)와 open_chat_url(오픈채팅 링크)은 두 당사자만 봐야 하는 값이다.
--         open_chat_url 은 일정이 확정된 뒤에만 응답에 내보낸다.
--       [시각] 모든 DATETIME(6) 은 다른 테이블과 같이 UTC 기준이다.
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.
--
-- 인덱스
--   uk_coffee_chat_requests_requester_request_key (requester_member_id, request_key)
--     같은 신청자가 같은 요청 키로 두 건을 만들지 못하게 한다. 재전송 조회도 이 인덱스로 찾는다.
--   idx_coffee_chat_requests_requester_status_receiver (requester_member_id, status, receiver_member_id)
--     신청 가능 여부 판정: 신청자가 보낸 신청 중 응답 기한이 남은 대기 신청 전부와, 특정 상대에게 보낸 신청 가운데
--     거절·만료된 지 7일이 지나지 않은 것을 읽는다. 기수로 거르지 않으므로 cohort_id 는 넣지 않는다.
--     기한·거절 시각 조건은 신청자 한 명의 행 안에서 걸러도 되는 양이라 인덱스 컬럼에 넣지 않는다.
--     requester_member_id 외래키의 인덱스이기도 하다.
--   idx_coffee_chat_requests_receiver_cohort_status (receiver_member_id, cohort_id, status)
--     받은 신청 목록(후속 작업)과 회원 영구 삭제 때 받은 신청 찾기에 쓴다. receiver_member_id 외래키의 인덱스이기도 하다.
--   uk_coffee_chat_request_rounds_request_round (coffee_chat_request_id, round_no)
--     한 신청에 같은 회차 번호가 두 번 생기지 않게 한다. 신청의 회차를 번호순으로 읽는 데도 쓴다.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] coffee_chat_requests 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_requests (
    coffee_chat_request_id BIGINT       NOT NULL AUTO_INCREMENT,
    cohort_id              BIGINT       NOT NULL COMMENT 'cohorts.cohort_id (논리 참조). 신청이 만들어진 기수',
    requester_member_id    BIGINT       NOT NULL COMMENT '신청자. members.member_id',
    requester_is_test_account BIT(1)    NOT NULL COMMENT '신청할 때 신청자가 QA 계정이었는지. 통계 제외용',
    receiver_member_id     BIGINT       NOT NULL COMMENT '신청을 받은 회원. members.member_id',
    status                 VARCHAR(30)  NOT NULL COMMENT 'PENDING, CONFIRMED, REJECTED, EXPIRED',
    status_changed_at      DATETIME(6)  NOT NULL COMMENT '지금 상태가 된 시각',
    story                  VARCHAR(300) NOT NULL COMMENT '신청자가 남긴 이야기',
    place_name             VARCHAR(100) NOT NULL COMMENT '제안 장소 이름',
    place_address          VARCHAR(255) NOT NULL COMMENT '제안 장소 주소. 주소가 없는 장소는 빈 문자열',
    place_map_url          VARCHAR(1000) NOT NULL COMMENT '제안 장소 지도 링크 (http 또는 https)',
    open_chat_url          VARCHAR(255) NOT NULL COMMENT '오픈채팅 링크. 확정 뒤 두 당사자에게만 노출',
    current_round_no       INT          NOT NULL COMMENT '지금 응답을 기다리는 회차 번호',
    response_due_at        DATETIME(6)  NOT NULL COMMENT '지금 회차의 응답 기한',
    request_key            VARCHAR(36)  NULL     COMMENT '중복 생성 방지용 요청 키 (UUID 소문자)',
    requested_at           DATETIME(6)  NOT NULL COMMENT '신청 시각',
    created_at             DATETIME(6)  NOT NULL,
    updated_at             DATETIME(6)  NOT NULL,
    PRIMARY KEY (coffee_chat_request_id),
    CONSTRAINT uk_coffee_chat_requests_requester_request_key UNIQUE (requester_member_id, request_key),
    INDEX idx_coffee_chat_requests_requester_status_receiver
        (requester_member_id, status, receiver_member_id),
    INDEX idx_coffee_chat_requests_receiver_cohort_status (receiver_member_id, cohort_id, status),
    CONSTRAINT fk_coffee_chat_requests_requester
        FOREIGN KEY (requester_member_id) REFERENCES members (member_id),
    CONSTRAINT fk_coffee_chat_requests_receiver
        FOREIGN KEY (receiver_member_id) REFERENCES members (member_id),
    CONSTRAINT chk_coffee_chat_requests_members CHECK (requester_member_id <> receiver_member_id),
    CONSTRAINT chk_coffee_chat_requests_round_no CHECK (current_round_no >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 신청 (신청 한 건 = 한 행)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] coffee_chat_request_rounds 테이블 생성 (DDL)
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS coffee_chat_request_rounds (
    coffee_chat_request_round_id BIGINT      NOT NULL AUTO_INCREMENT,
    coffee_chat_request_id       BIGINT      NOT NULL COMMENT 'coffee_chat_requests.coffee_chat_request_id',
    round_no                     INT         NOT NULL COMMENT '회차 번호. 최초 신청이 1',
    proposer_member_id           BIGINT      NOT NULL COMMENT '이 회차의 일정을 제안한 회원',
    responder_member_id          BIGINT      NOT NULL COMMENT '이 회차에 응답해야 하는 회원',
    first_proposed_at            DATETIME(6) NOT NULL COMMENT '후보 일시 1 (커피챗 시작 시각)',
    second_proposed_at           DATETIME(6) NOT NULL COMMENT '후보 일시 2 (커피챗 시작 시각)',
    response_due_at              DATETIME(6) NOT NULL COMMENT '이 회차의 응답 기한',
    created_at                   DATETIME(6) NOT NULL,
    PRIMARY KEY (coffee_chat_request_round_id),
    CONSTRAINT uk_coffee_chat_request_rounds_request_round UNIQUE (coffee_chat_request_id, round_no),
    CONSTRAINT fk_coffee_chat_request_rounds_request
        FOREIGN KEY (coffee_chat_request_id) REFERENCES coffee_chat_requests (coffee_chat_request_id),
    CONSTRAINT chk_coffee_chat_request_rounds_round_no CHECK (round_no >= 1),
    CONSTRAINT chk_coffee_chat_request_rounds_members CHECK (proposer_member_id <> responder_member_id),
    CONSTRAINT chk_coffee_chat_request_rounds_times CHECK (first_proposed_at <> second_proposed_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커피챗 일정 제안 회차 (제안 한 번 = 한 행)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_requests', 'coffee_chat_request_rounds')
ORDER BY TABLE_NAME;

-- 기대값: coffee_chat_request_rounds, coffee_chat_requests (2행)

SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_requests', 'coffee_chat_request_rounds')
ORDER BY TABLE_NAME, ORDINAL_POSITION;

-- 기대값: coffee_chat_requests 18개 컬럼(request_key varchar(36) YES 만 NULL 허용,
--         requester_is_test_account bit(1) NO, story varchar(300) NO,
--         open_chat_url varchar(255) NO, place_map_url varchar(1000) NO),
--         coffee_chat_request_rounds 9개 컬럼(모두 NO)

SELECT TABLE_NAME, INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS index_columns
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('coffee_chat_requests', 'coffee_chat_request_rounds')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;

-- 기대값: 각 테이블의 PRIMARY 와
--   uk_coffee_chat_requests_requester_request_key (requester_member_id,request_key, NON_UNIQUE=0)
--   idx_coffee_chat_requests_requester_status_receiver (requester_member_id,status,receiver_member_id, NON_UNIQUE=1)
--   idx_coffee_chat_requests_receiver_cohort_status (receiver_member_id,cohort_id,status, NON_UNIQUE=1)
--   uk_coffee_chat_request_rounds_request_round (coffee_chat_request_id,round_no, NON_UNIQUE=0)

SELECT rc.TABLE_NAME, rc.CONSTRAINT_NAME, k.COLUMN_NAME, rc.REFERENCED_TABLE_NAME, k.REFERENCED_COLUMN_NAME, rc.DELETE_RULE
FROM information_schema.REFERENTIAL_CONSTRAINTS rc
JOIN information_schema.KEY_COLUMN_USAGE k
  ON k.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
 AND k.CONSTRAINT_NAME   = rc.CONSTRAINT_NAME
 AND k.TABLE_NAME        = rc.TABLE_NAME
WHERE rc.CONSTRAINT_SCHEMA = DATABASE()
  AND rc.TABLE_NAME IN ('coffee_chat_requests', 'coffee_chat_request_rounds')
ORDER BY rc.TABLE_NAME, rc.CONSTRAINT_NAME;

-- 기대값: 3행, DELETE_RULE 은 모두 CASCADE 가 아니다(NO ACTION 또는 RESTRICT)
--   coffee_chat_request_rounds / fk_coffee_chat_request_rounds_request / coffee_chat_request_id → coffee_chat_requests.coffee_chat_request_id
--   coffee_chat_requests       / fk_coffee_chat_requests_receiver      / receiver_member_id     → members.member_id
--   coffee_chat_requests       / fk_coffee_chat_requests_requester     / requester_member_id    → members.member_id

SELECT tc.TABLE_NAME, tc.CONSTRAINT_NAME, tc.ENFORCED, cc.CHECK_CLAUSE
FROM information_schema.TABLE_CONSTRAINTS tc
JOIN information_schema.CHECK_CONSTRAINTS cc
  ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
 AND cc.CONSTRAINT_NAME   = tc.CONSTRAINT_NAME
WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
  AND tc.TABLE_NAME IN ('coffee_chat_requests', 'coffee_chat_request_rounds')
  AND tc.CONSTRAINT_TYPE = 'CHECK'
ORDER BY tc.TABLE_NAME, tc.CONSTRAINT_NAME;

-- 기대값: 5행, ENFORCED 는 모두 YES
--   chk_coffee_chat_request_rounds_members  : proposer_member_id <> responder_member_id
--   chk_coffee_chat_request_rounds_round_no : round_no >= 1
--   chk_coffee_chat_request_rounds_times    : first_proposed_at <> second_proposed_at
--   chk_coffee_chat_requests_members        : requester_member_id <> receiver_member_id
--   chk_coffee_chat_requests_round_no       : current_round_no >= 1

SELECT COUNT(*) AS request_without_current_round
FROM coffee_chat_requests r
WHERE NOT EXISTS (
    SELECT 1
    FROM coffee_chat_request_rounds d
    WHERE d.coffee_chat_request_id = r.coffee_chat_request_id
      AND d.round_no = r.current_round_no
      AND d.response_due_at = r.response_due_at
);

-- 기대값: 0 (모든 신청에 현재 회차 행이 있고 응답 기한이 같다)
