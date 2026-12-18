package core.domain.rollingPaper.vo

@JvmInline
value class RollingPaperGiftId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
