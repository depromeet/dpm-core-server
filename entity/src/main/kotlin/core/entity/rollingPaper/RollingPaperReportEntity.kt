package core.entity.rollingPaper

import core.domain.rollingPaper.aggregate.RollingPaperReport
import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperReportId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

@Entity
@Table(
    name = "rolling_paper_reports",
    // 마이그레이션 SQL 과 동일하게 선언한다. 운영은 SQL 이 소스이고, 통합 테스트(ddl-auto=create)에서 이 선언으로 제약이 재현된다.
    // rolling_paper_id·reporter_id 는 논리 참조다(물리 FK 없음, 레포 관례).
    uniqueConstraints = [
        UniqueConstraint(
            name = RollingPaperReportEntity.REPORT_UNIQUE_CONSTRAINT,
            columnNames = ["rolling_paper_id", "reporter_id"],
        ),
    ],
    // rolling_paper_id 단독 조회는 UNIQUE 선두 컬럼이 커버하므로 따로 인덱스를 두지 않는다.
    // reporter_id 는 UNIQUE 의 두 번째 컬럼이라 단독 인덱스가 필요하다(회원 영구 삭제 시 reporter_id 로 정리).
    indexes = [
        Index(name = "idx_rolling_paper_reports_reporter", columnList = "reporter_id"),
    ],
)
class RollingPaperReportEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rolling_paper_report_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "rolling_paper_id", nullable = false)
    val rollingPaperId: Long,
    @Column(name = "reporter_id", nullable = false)
    val reporterId: Long,
    @Column(name = "reason", nullable = false, length = 50)
    val reason: String,
    @Column(name = "detail", nullable = true, length = 100)
    val detail: String? = null,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
) {
    fun toDomain(): RollingPaperReport =
        RollingPaperReport(
            id = RollingPaperReportId(this.id),
            rollingPaperId = RollingPaperId(this.rollingPaperId),
            reporterId = RollingPaperMemberId(this.reporterId),
            reason = RollingPaperReportReason.valueOf(this.reason),
            detail = this.detail,
            createdAt = this.createdAt,
        )

    companion object {
        const val REPORT_UNIQUE_CONSTRAINT = "uk_rolling_paper_reports_paper_reporter"

        fun from(domainModel: RollingPaperReport): RollingPaperReportEntity =
            RollingPaperReportEntity(
                id = domainModel.id?.value ?: 0L,
                rollingPaperId = domainModel.rollingPaperId.value,
                reporterId = domainModel.reporterId.value,
                reason = domainModel.reason.name,
                detail = domainModel.detail,
                createdAt = domainModel.createdAt,
            )
    }
}
