-- =============================================================================
-- 2026-12-02 · 롤링페이퍼 참여자·외부인 테이블 추가 (#781)
-- =============================================================================
-- 목적: 외부인(디프만 회원이 아닌 사람)도 초대링크로 롤링페이퍼를 주고받을 수 있게 한다.
--       1) external_members 생성 (디프만 밖 사람)
--       2) rolling_paper_members 생성 (롤페 참여자, 회원 또는 외부인 1인 1행)
--       rolling_papers 를 참여자 기반으로 바꾸는 변경은 다음 파일(2612022110_rolling_papers_participants.sql)에서 한다.
-- 선행: 없음 (members, rolling_papers 와 독립적인 신규 테이블. 파일명 타임스탬프상 2611301146 뒤에 적용된다)
-- 후행: 2612022110_rolling_papers_participants.sql (작성 API 전환), 외부인 로그인
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       새 테이블만 추가하므로 기존 코드에 영향이 없다.
--       컬럼 타입·이름은 ExternalMemberEntity, RollingPaperMemberEntity 와 정확히 일치한다.
--       물리 FK 는 걸지 않는다 (레포 관례). member_id, external_member_id 는 논리 참조다.
--       디퍼 여부는 저장하지 않는다. member_id 가 있어도 디퍼가 아닐 수 있으며(PENDING, OB 등) 디퍼 판단은 애플리케이션이 매 요청 계산한다.
--       invite_slug 는 소문자+숫자만 쓴다. 테이블 정렬 규칙(utf8mb4_unicode_ci)이 대소문자를 구분하지 않기 때문이다.
--       external_id 는 소셜 식별값이라 대소문자를 보존해야 하므로 컬럼을 utf8mb4_bin 으로 둔다
--       (그래야 (provider, external_id) UNIQUE·조회에서 대소문자가 다른 계정이 같은 것으로 섞이지 않는다).
--       CHECK 제약은 MySQL 8.0.16 이상에서 실제로 검사된다.
--       MySQL DDL은 암묵적으로 COMMIT되므로 START TRANSACTION으로 DDL 롤백을 보장하지 않는다.
--       IF NOT EXISTS는 기존 구조를 보정하지 않으므로 재실행 시에도 VERIFY를 확인한다.

-- -----------------------------------------------------------------------------
-- [1] external_members 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS external_members (
    external_member_id BIGINT       NOT NULL AUTO_INCREMENT,
    provider           VARCHAR(20)  NOT NULL COMMENT 'KAKAO, APPLE',
    external_id        VARCHAR(255) NOT NULL COLLATE utf8mb4_bin COMMENT '소셜 제공자 회원 식별값 (대소문자 구분)',
    name               VARCHAR(100) NOT NULL COMMENT '롤페 표시 이름',
    email              VARCHAR(255) NULL     COMMENT '제공자 이메일 (미동의 시 NULL)',
    created_at         DATETIME(6)  NULL,
    updated_at         DATETIME(6)  NULL,
    deleted_at         DATETIME(6)  NULL,
    PRIMARY KEY (external_member_id),
    CONSTRAINT uk_external_members_provider_external UNIQUE (provider, external_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='롤링페이퍼 외부인 (디프만 회원이 아닌 사람)';

COMMIT;

-- -----------------------------------------------------------------------------
-- [2] rolling_paper_members 생성
-- -----------------------------------------------------------------------------
START TRANSACTION;

CREATE TABLE IF NOT EXISTS rolling_paper_members (
    rolling_paper_member_id BIGINT      NOT NULL AUTO_INCREMENT,
    member_id               BIGINT      NULL     COMMENT 'members.member_id (디프만 회원이면 값)',
    external_member_id      BIGINT      NULL     COMMENT 'external_members.external_member_id (외부인이면 값)',
    invite_slug             VARCHAR(32) NOT NULL COMMENT '초대링크용 랜덤 값 (소문자+숫자)',
    created_at              DATETIME(6) NULL,
    updated_at              DATETIME(6) NULL,
    PRIMARY KEY (rolling_paper_member_id),
    CONSTRAINT uk_rolling_paper_members_member UNIQUE (member_id),
    CONSTRAINT uk_rolling_paper_members_external_member UNIQUE (external_member_id),
    CONSTRAINT uk_rolling_paper_members_invite_slug UNIQUE (invite_slug),
    CONSTRAINT chk_rolling_paper_members_owner CHECK (
        (member_id IS NOT NULL AND external_member_id IS NULL)
        OR (member_id IS NULL AND external_member_id IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='롤링페이퍼 참여자 (회원 또는 외부인 1인 1행)';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
SELECT TABLE_NAME
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('external_members', 'rolling_paper_members')
ORDER BY TABLE_NAME;
-- 기대: external_members, rolling_paper_members (2행)

-- 컬럼 타입·널 여부가 엔티티(validate)와 맞는지 확인
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('external_members', 'rolling_paper_members')
ORDER BY TABLE_NAME, ORDINAL_POSITION;
-- 기대:
--   external_members      external_member_id bigint NO / provider varchar(20) NO / external_id varchar(255) NO /
--                         name varchar(100) NO / email varchar(255) YES / created_at,updated_at,deleted_at datetime(6) YES
--   rolling_paper_members rolling_paper_member_id bigint NO / member_id bigint YES / external_member_id bigint YES /
--                         invite_slug varchar(32) NO / created_at,updated_at datetime(6) YES

-- external_id 가 대소문자 구분(utf8mb4_bin)인지 확인
SELECT COLUMN_NAME, COLLATION_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'external_members'
  AND COLUMN_NAME = 'external_id';
-- 기대: external_id / utf8mb4_bin

SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('external_members', 'rolling_paper_members')
GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
ORDER BY TABLE_NAME, INDEX_NAME;
-- 기대:
--   external_members      PRIMARY(external_member_id, 0)
--                         uk_external_members_provider_external(provider,external_id, 0)
--   rolling_paper_members PRIMARY(rolling_paper_member_id, 0)
--                         uk_rolling_paper_members_member(member_id, 0)
--                         uk_rolling_paper_members_external_member(external_member_id, 0)
--                         uk_rolling_paper_members_invite_slug(invite_slug, 0)

SELECT CONSTRAINT_NAME, CHECK_CLAUSE
FROM information_schema.CHECK_CONSTRAINTS
WHERE CONSTRAINT_SCHEMA = DATABASE()
  AND CONSTRAINT_NAME = 'chk_rolling_paper_members_owner';
-- 기대: 1행 (member_id/external_member_id 중 정확히 하나만 허용)

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 테이블을 사용하는 애플리케이션 버전을 먼저 내린다.
-- (ddl-auto: validate 라 엔티티가 참조하는 테이블이 없으면 기동 실패)
-- 2612022110_rolling_papers_participants.sql 이 적용돼 있다면 그쪽을 먼저 롤백한다.
--
--   DROP TABLE IF EXISTS rolling_paper_members;
--   DROP TABLE IF EXISTS external_members;
