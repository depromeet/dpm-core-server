package core.domain.rollingPaper.vo

@JvmInline
value class RollingPaperMemberId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
