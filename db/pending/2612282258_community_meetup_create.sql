-- =============================================================================
-- 2026-12-28 · 커뮤니티 모임(community meetup) 테이블·권한 추가
-- =============================================================================
-- 목적: 커뮤니티 > 모임 기능의 저장소를 준비한다.
--       1) community_meetups 테이블
--       2) community_meetup_participants 테이블
--       3) 신규 권한 4종(resource='MEETUP' x action=CREATE/READ/UPDATE + 전용 PARTICIPANT_CREATE)
--          + role_permissions 매트릭스 보강
-- 선행: roles / permissions / role_permissions 시드 (2610192309/2609142320_role_system_seed.sql) 완료 상태여야 한다.
-- 후행: 애플리케이션 ddl-auto: validate 이므로 이 스크립트 적용 후 배포한다.
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 다기수 격리 없음(cohort_id 컬럼 두지 않는다). 장소는 네이버 결과 3필드 + 상세 위치 1필드 스냅샷.
--       물리 FK 는 두지 않는다(레포 관례: 참여자/운영자 영구 삭제·탈퇴를 막지 않기 위함).
--       MySQL DDL 은 암묵적으로 COMMIT 되므로 START TRANSACTION 으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS 는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY 를 확인한다.
--
-- 적용 순서:
--   [1] community_meetups 테이블 DDL
--   [2] community_meetup_participants 테이블 DDL
--   [3] permissions 시드 (MEETUP 네 액션)
--   [4] role_permissions 매트릭스: MASTER/CORE/ORGANIZER/DEEPER 전원에게 4종 부여
-- =============================================================================

-- -----------------------------------------------------------------------------
-- [1] community_meetups 테이블 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS community_meetups (
    community_meetup_id          BIGINT        NOT NULL AUTO_INCREMENT,
    host_member_id               BIGINT        NOT NULL,
    category                     VARCHAR(50)   NOT NULL,                  -- CAREER/STUDY_WORK/FOOD_SOCIAL/SPORTS_HOBBY
    title                        VARCHAR(50)   NOT NULL,                  -- 1~20자 (+여유)
    description                  VARCHAR(1000) NOT NULL,                  -- 1~500자 (+여유)
    meet_at                      DATETIME(6)   NOT NULL,                  -- LocalDateTime (Asia/Seoul wall-clock)
    place_name                   VARCHAR(200)  NOT NULL,                  -- 네이버 title 또는 직접 입력
    place_address                VARCHAR(300)  NOT NULL DEFAULT '',       -- roadAddress || address, 직접 입력시 ''
    place_naver_map_url          VARCHAR(500)  NOT NULL DEFAULT '',       -- 네이버 응답 link, 직접 입력시 ''
    place_detail                 VARCHAR(200)  NULL,                      -- 상세 위치 (선택)
    capacity                     INT           NOT NULL,                  -- 전체 인원(개설자 포함)
    representative_image_id      BIGINT        NULL,                      -- 공통 이미지 테이블 FK (물리 FK 없음)
    open_chat_link               VARCHAR(500)  NULL,                      -- https:// 로 시작, 500자 이하
    open_chat_registered_at      DATETIME(6)   NULL,                      -- F3-03 최초 등록 알림 중복 방지
    status                       VARCHAR(30)   NOT NULL,                  -- OPEN/FULL/CLOSED/CANCELED
    canceled_at                  DATETIME(6)   NULL,
    first_join_notified_at       DATETIME(6)   NULL,                      -- 첫 참여 알림 중복 방지
    reminder_sent_at             DATETIME(6)   NULL,                      -- 시작 1시간 전 리마인드 중복 방지
    created_at                   DATETIME(6)   NOT NULL,
    updated_at                   DATETIME(6)   NOT NULL,
    deleted_at                   DATETIME(6)   NULL,
    PRIMARY KEY (community_meetup_id),
    INDEX idx_meetup_active (status, deleted_at, meet_at),
    INDEX idx_meetup_host (host_member_id, deleted_at),
    INDEX idx_meetup_reminder_pending (status, deleted_at, meet_at, reminder_sent_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커뮤니티 모임. 기수·세션 무관 전역 엔티티';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] community_meetup_participants 테이블 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS community_meetup_participants (
    community_meetup_participant_id BIGINT       NOT NULL AUTO_INCREMENT,
    community_meetup_id             BIGINT       NOT NULL,
    member_id                       BIGINT       NOT NULL,
    joined_at                       DATETIME(6)  NOT NULL,
    canceled_at                     DATETIME(6)  NULL,
    PRIMARY KEY (community_meetup_participant_id),
    -- 재참여 허용: canceled_at 이 다르면 (meetup_id, member_id) 중복 insert 가능.
    -- 활성 중복 참여는 (null == null → false) 로 자연히 하나만 유지된다.
    UNIQUE KEY uk_meetup_participant_active (community_meetup_id, member_id, canceled_at),
    INDEX idx_participant_meetup (community_meetup_id, canceled_at),
    INDEX idx_participant_member (member_id, canceled_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='커뮤니티 모임 참여자. canceled_at 이 null 인 레코드 1건이 활성 참여를 표현';

COMMIT;

-- -----------------------------------------------------------------------------
-- [3] permissions 시드 — MEETUP 네 액션
-- -----------------------------------------------------------------------------
-- permissions 테이블은 (resource, action) 로 구성된다 (2609142320_role_system_seed.sql 참조).
-- 설계 문서의 'create:meetup-participant' 는 (MEETUP, PARTICIPANT_CREATE) 로 매핑한다.
START TRANSACTION;

INSERT INTO permissions (resource, action)
SELECT 'MEETUP', 'READ' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE resource = 'MEETUP' AND action = 'READ');

INSERT INTO permissions (resource, action)
SELECT 'MEETUP', 'CREATE' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE resource = 'MEETUP' AND action = 'CREATE');

INSERT INTO permissions (resource, action)
SELECT 'MEETUP', 'UPDATE' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE resource = 'MEETUP' AND action = 'UPDATE');

INSERT INTO permissions (resource, action)
SELECT 'MEETUP', 'PARTICIPANT_CREATE' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM permissions WHERE resource = 'MEETUP' AND action = 'PARTICIPANT_CREATE');

COMMIT;

-- -----------------------------------------------------------------------------
-- [4] role_permissions 매트릭스
--     DEEPER / ORGANIZER / CORE / MASTER 전원에게 MEETUP 4종 부여.
--     GUEST 는 부여하지 않는다 (디퍼가 아니면 커뮤니티 모임 사용 불가).
-- -----------------------------------------------------------------------------
START TRANSACTION;

INSERT INTO role_permissions (role_id, permission_id, granted_at)
SELECT r.role_id, p.permission_id, NOW()
FROM roles r
JOIN permissions p
  ON p.resource = 'MEETUP' AND p.action IN ('READ', 'CREATE', 'UPDATE', 'PARTICIPANT_CREATE')
WHERE r.name IN ('MASTER', 'CORE', 'ORGANIZER', 'DEEPER')
  AND NOT EXISTS (
    SELECT 1 FROM role_permissions rp2
    WHERE rp2.role_id = r.role_id
      AND rp2.permission_id = p.permission_id
      AND rp2.revoked_at IS NULL
  );

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
-- [1] 테이블 2종 존재
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('community_meetups', 'community_meetup_participants')
ORDER BY TABLE_NAME;
-- 기대: community_meetup_participants, community_meetups

-- [2] 인덱스 확인
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('community_meetups', 'community_meetup_participants')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;
-- 기대: community_meetups: PRIMARY, idx_meetup_active, idx_meetup_host, idx_meetup_reminder_pending
--       community_meetup_participants: PRIMARY, uk_meetup_participant_active(UNIQUE), idx_participant_meetup, idx_participant_member

-- [3] 권한 4종
SELECT p.resource, p.action
FROM permissions p
WHERE p.resource = 'MEETUP'
ORDER BY p.action;
-- 기대: MEETUP/CREATE, MEETUP/PARTICIPANT_CREATE, MEETUP/READ, MEETUP/UPDATE

-- [4] 역할별 부여 (MASTER/CORE/ORGANIZER/DEEPER 는 4건, GUEST 는 0건)
SELECT r.name AS role, COUNT(rp.permission_id) AS meetup_perm_count
FROM roles r
LEFT JOIN role_permissions rp
  ON rp.role_id = r.role_id AND rp.revoked_at IS NULL
LEFT JOIN permissions p
  ON p.permission_id = rp.permission_id AND p.resource = 'MEETUP'
WHERE r.name IN ('MASTER', 'CORE', 'ORGANIZER', 'DEEPER', 'GUEST')
GROUP BY r.name
ORDER BY r.name;

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 테이블을 사용하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 테이블이 없으면 기동 실패)
--
--   START TRANSACTION;
--   DELETE rp FROM role_permissions rp
--     JOIN permissions p ON p.permission_id = rp.permission_id
--    WHERE p.resource = 'MEETUP';
--   DELETE FROM permissions WHERE resource = 'MEETUP';
--   DROP TABLE IF EXISTS community_meetup_participants;
--   DROP TABLE IF EXISTS community_meetups;
--   COMMIT;
