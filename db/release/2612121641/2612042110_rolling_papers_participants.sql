-- =============================================================================
-- 2026-12-04 · rolling_papers 참여자 기반 전환 + 답장 명시 (#782)
-- =============================================================================
-- 목적: 롤링페이퍼가 회원 id 대신 참여자 id 를 가리키게 하고, 답장을 추론 대신 명시한다.
--       1) sender_id, receiver_id 는 타입 그대로 두고 의미를 rolling_paper_members.rolling_paper_member_id 로 바꾼다
--          (컬럼 DDL 변경 없음 — 적용 시점에 rolling_papers 데이터가 없어 값 변환 불필요. 코멘트만 갱신)
--       2) is_reply 삭제, reply_to_id 추가 (답장 대상 rolling_paper_id)
--       3) idx_rolling_papers_reply 삭제 (이 인덱스를 쓰던 "두 사람 사이 최근 글 조회" 제거)
-- 선행: 2611301146_rolling_papers.sql (rolling_papers 생성), 2612032100_rolling_paper_participants.sql (참여자 테이블)
-- 후행: 없음
-- 검증: 파일 하단 VERIFY 섹션 (읽기 전용)
-- 주의: 애플리케이션이 ddl-auto: validate 이므로 이 스크립트를 먼저 적용한 뒤 배포해야 한다.
--       현재 develop 코드(is_reply 사용)와 맞지 않으므로, 이 변경을 반영한 PR(#782) 이 머지되기 직전에 적용한다.
--       컬럼 타입·이름은 RollingPaperEntity 와 정확히 일치한다 (sender_id/receiver_id 는 BIGINT 그대로, 의미만 바뀐다).
--       reply_to_id 는 논리 참조다 (물리 FK 없음, 레포 관례).
--       ★ 데이터 주의: sender_id/receiver_id 의미가 member_id → 참여자 id 로 바뀐다. 적용 시점에 rolling_papers 가
--         비어 있어야 한다(이벤트 시작 2026-12-14 전이라 실데이터 없음 전제). 테스트로 쌓인 행이 있으면 [0] 을 직접 실행해 비운다.
--       uk_rolling_papers_sender_request(sender_id, request_key) 유지 → 이제 '참여자 id + request_key' 단위 중복 방지.
--       MySQL DDL은 암묵적으로 COMMIT되므로 START TRANSACTION으로 DDL 롤백을 보장하지 않는다.
--       information_schema 가드 + PREPARE/EXECUTE 로 재실행 안전하게 작성한다 (db/README.md 관례).

-- -----------------------------------------------------------------------------
-- [0] (선택) 기존 데이터 정리 — 적용 전 의도적으로만 실행
-- -----------------------------------------------------------------------------
-- sender_id/receiver_id 의미 전환으로 기존 행은 더 이상 유효하지 않다. 비어 있어야 정상이지만,
-- 테스트로 쌓인 행이 있으면 아래를 '직접' 실행해 비운다. (자동 실행 방지 위해 주석 처리)
--
--   DELETE FROM rolling_papers;

-- -----------------------------------------------------------------------------
-- [1] rolling_papers 변경 (참여자 기반 전환, 답장 명시)
-- -----------------------------------------------------------------------------
START TRANSACTION;

-- [1-1] reply_to_id 추가
SET @has_reply_to := (SELECT COUNT(*) FROM information_schema.columns
                      WHERE table_schema=DATABASE() AND table_name='rolling_papers' AND column_name='reply_to_id');
SET @sql1 := IF(@has_reply_to=0,
    'ALTER TABLE rolling_papers ADD COLUMN reply_to_id BIGINT NULL COMMENT ''답장 대상 rolling_paper_id (이어서 답장하기로 쓴 경우만, 아니면 NULL)'' AFTER content',
    'SELECT 1');
PREPARE s1 FROM @sql1; EXECUTE s1; DEALLOCATE PREPARE s1;

-- [1-2] is_reply 삭제
SET @has_is_reply := (SELECT COUNT(*) FROM information_schema.columns
                      WHERE table_schema=DATABASE() AND table_name='rolling_papers' AND column_name='is_reply');
SET @sql2 := IF(@has_is_reply=1,
    'ALTER TABLE rolling_papers DROP COLUMN is_reply',
    'SELECT 1');
PREPARE s2 FROM @sql2; EXECUTE s2; DEALLOCATE PREPARE s2;

-- [1-3] idx_rolling_papers_reply 삭제
SET @has_reply_idx := (SELECT COUNT(*) FROM information_schema.statistics
                       WHERE table_schema=DATABASE() AND table_name='rolling_papers' AND index_name='idx_rolling_papers_reply');
SET @sql3 := IF(@has_reply_idx>0,
    'ALTER TABLE rolling_papers DROP INDEX idx_rolling_papers_reply',
    'SELECT 1');
PREPARE s3 FROM @sql3; EXECUTE s3; DEALLOCATE PREPARE s3;

-- [1-4] sender_id/receiver_id 의미 전환을 컬럼 코멘트에 기록 (타입·널 여부 불변 → validate 영향 없음, 재실행 안전)
ALTER TABLE rolling_papers
    MODIFY COLUMN sender_id   BIGINT NOT NULL COMMENT 'rolling_paper_members.rolling_paper_member_id (보낸 참여자)',
    MODIFY COLUMN receiver_id BIGINT NOT NULL COMMENT 'rolling_paper_members.rolling_paper_member_id (받는 참여자)';

-- [1-5] 테이블 코멘트에도 의미 요약 기록
ALTER TABLE rolling_papers
    COMMENT='롤링페이퍼 메시지 (크리스마스 이벤트, 같은 사람에게 여러 장 허용). sender_id·receiver_id = rolling_paper_members.rolling_paper_member_id';

COMMIT;

-- =============================================================================
-- VERIFY (읽기 전용 — 적용 결과 확인용)
-- =============================================================================
-- is_reply 제거 / reply_to_id 추가 / sender·receiver 타입 유지 확인
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_papers'
  AND COLUMN_NAME IN ('reply_to_id', 'is_reply', 'sender_id', 'receiver_id')
ORDER BY COLUMN_NAME;
-- 기대: is_reply 없음 / receiver_id bigint NO / reply_to_id bigint YES / sender_id bigint NO (3행)

-- 인덱스 상태 (reply 추론 인덱스 제거, uk·수신·발신 인덱스 유지)
SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'rolling_papers'
GROUP BY INDEX_NAME, NON_UNIQUE
ORDER BY INDEX_NAME;
-- 기대: PRIMARY(rolling_paper_id, 0)
--       uk_rolling_papers_sender_request(sender_id,request_key, 0)
--       idx_rolling_papers_receiver(receiver_id,created_at, 1)
--       idx_rolling_papers_sender(sender_id,created_at, 1)
--       (idx_rolling_papers_reply 없음)

-- =============================================================================
-- ROLLBACK (수동 — 필요 시 주석을 해제해 실행)
-- =============================================================================
-- 롤백 전에 이 스키마를 사용하는 애플리케이션 버전(#782)을 먼저 내린다.
-- reply_to_id 값은 사라지고 is_reply 는 기본값(0)으로 채워진다. sender/receiver 는 참여자 id 그대로이므로 데이터는 비워야 한다.
--
--   START TRANSACTION;
--   ALTER TABLE rolling_papers ADD COLUMN is_reply BIT(1) NOT NULL DEFAULT b'0' AFTER content;
--   ALTER TABLE rolling_papers DROP COLUMN reply_to_id;
--   ALTER TABLE rolling_papers ADD INDEX idx_rolling_papers_reply (sender_id, receiver_id, created_at);
--   ALTER TABLE rolling_papers COMMENT='디퍼 롤링페이퍼 메시지 (크리스마스 이벤트, 같은 사람에게 여러 장 허용)';
--   COMMIT;
