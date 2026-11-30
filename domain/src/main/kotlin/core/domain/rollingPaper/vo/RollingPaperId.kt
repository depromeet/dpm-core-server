package core.domain.rollingPaper.vo

@JvmInline
value class RollingPaperId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
