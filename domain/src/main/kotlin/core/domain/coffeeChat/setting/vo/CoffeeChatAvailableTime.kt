package core.domain.coffeeChat.setting.vo

import core.domain.coffeeChat.setting.exception.CoffeeChatAvailableTimeViolation
import core.domain.coffeeChat.setting.exception.InvalidCoffeeChatAvailableTimeException
import java.time.DayOfWeek

/**
 * 커피챗 가능한 시간 한 줄. 설정 화면의 한 줄(요일 여러 개 + 시작 시각 + 끝 시각 + 선택 메모)과 1:1 이다.
 *
 * - 요일과 시각은 KST 벽시계 값이다. 시각은 자정부터 센 분(0, 30, 60 …)으로 다룬다.
 * - 구간은 반개구간 `[startMinute, endMinute)` 이다. 14:00 에 끝나는 줄과 14:00 에 시작하는 줄은 겹치지 않는다.
 * - 같은 날 안의 구간만 받는다. 끝 시각만 24:00(1440분)까지 쓸 수 있어 23:30 ~ 24:00 이 마지막 칸이다.
 *   24:00 에 시작하는 줄과 자정을 넘는 구간(끝 시각이 시작 시각보다 늦지 않음)은 받지 않는다.
 * - 약속 한 건의 실제 소요 시간과 신청할 수 있는 마지막 시작 시각은 이 값으로 정하지 않는다.
 */
class CoffeeChatAvailableTime private constructor(
    val daysOfWeek: Set<DayOfWeek>,
    val startMinute: Int,
    val endMinute: Int,
    val memo: String?,
) {
    /** 같은 요일을 하나라도 공유하면서 시간이 겹치면 true. 끝과 시작이 맞닿기만 한 구간은 겹치지 않는다. */
    fun overlaps(other: CoffeeChatAvailableTime): Boolean =
        startMinute < other.endMinute &&
            other.startMinute < endMinute &&
            daysOfWeek.any { it in other.daysOfWeek }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CoffeeChatAvailableTime) return false
        return daysOfWeek == other.daysOfWeek &&
            startMinute == other.startMinute &&
            endMinute == other.endMinute &&
            memo == other.memo
    }

    override fun hashCode(): Int {
        var result = daysOfWeek.hashCode()
        result = 31 * result + startMinute
        result = 31 * result + endMinute
        result = 31 * result + (memo?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "CoffeeChatAvailableTime(daysOfWeek=$daysOfWeek, startMinute=$startMinute, endMinute=$endMinute)"

    companion object {
        const val MINUTE_UNIT = 30
        const val MINUTES_PER_DAY = 24 * 60

        /**
         * 메모 컬럼(VARCHAR(255)) 크기를 지키기 위한 기술적 한도다. 기획에서 정한 글자 수 제한이 아니다.
         * 컬럼과 같은 기준인 유니코드 코드포인트 수로 센다. 이모지처럼 UTF-16 두 칸을 쓰는 글자도 한 글자다.
         */
        const val MAX_MEMO_LENGTH = 255

        /**
         * 입력값을 검증해 한 줄을 만든다. 규칙을 어기면 [InvalidCoffeeChatAvailableTimeException].
         * 공백뿐인 메모는 없는 것으로 저장한다.
         */
        fun of(
            daysOfWeek: Set<DayOfWeek>,
            startMinute: Int,
            endMinute: Int,
            memo: String?,
        ): CoffeeChatAvailableTime {
            if (daysOfWeek.isEmpty()) violation(CoffeeChatAvailableTimeViolation.EMPTY_DAYS)
            // 시작 시각은 00:00 ~ 23:59, 끝 시각은 24:00(1440분)까지다.
            if (startMinute !in 0 until MINUTES_PER_DAY || endMinute !in 0..MINUTES_PER_DAY) {
                violation(CoffeeChatAvailableTimeViolation.MINUTE_OUT_OF_RANGE)
            }
            if (startMinute % MINUTE_UNIT != 0 || endMinute % MINUTE_UNIT != 0) {
                violation(CoffeeChatAvailableTimeViolation.NOT_HALF_HOUR_UNIT)
            }
            if (startMinute >= endMinute) violation(CoffeeChatAvailableTimeViolation.REVERSED)
            val normalizedMemo = memo?.takeIf { it.isNotBlank() }
            if (normalizedMemo != null && normalizedMemo.codePointCount(0, normalizedMemo.length) > MAX_MEMO_LENGTH) {
                violation(CoffeeChatAvailableTimeViolation.MEMO_TOO_LONG)
            }
            return CoffeeChatAvailableTime(daysOfWeek.toSortedSet(), startMinute, endMinute, normalizedMemo)
        }

        /** 저장소에서 읽은 값을 그대로 복원한다. 입력 검증은 [of] 가 저장 전에 이미 마쳤다. */
        fun restore(
            daysOfWeek: Set<DayOfWeek>,
            startMinute: Int,
            endMinute: Int,
            memo: String?,
        ): CoffeeChatAvailableTime = CoffeeChatAvailableTime(daysOfWeek.toSortedSet(), startMinute, endMinute, memo)

        private fun violation(violation: CoffeeChatAvailableTimeViolation): Nothing =
            throw InvalidCoffeeChatAvailableTimeException(violation)
    }
}
