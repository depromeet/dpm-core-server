package core.domain.rollingPaper.vo

@JvmInline
value class RollingPaperReportId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
