package core.domain.rollingPaper.port.outbound

import core.domain.rollingPaper.aggregate.RollingPaperReport

/**
 * 롤링페이퍼 신고 영속성 포트.
 *
 * 같은 롤페를 같은 참여자가 다시 신고하면 UNIQUE(rolling_paper_id, reporter_id) 가 걸린다.
 * [save] 는 그 UNIQUE 충돌일 때만 [RollingPaperReportConflictException] 으로 바꿔 던지고(다른 무결성 오류는 그대로 전파),
 * 호출 측(서비스)이 이를 409 로 변환한다. INSERT 는 save 시점에 즉시 수행된다(IDENTITY) → 충돌이 catch 안에서 잡힌다.
 */
interface RollingPaperReportPersistencePort {
    fun save(report: RollingPaperReport): RollingPaperReport
}

/** 같은 롤페·같은 참여자의 중복 신고(UNIQUE 충돌)일 때만 던진다. */
class RollingPaperReportConflictException(
    cause: Throwable,
) : RuntimeException(cause)
