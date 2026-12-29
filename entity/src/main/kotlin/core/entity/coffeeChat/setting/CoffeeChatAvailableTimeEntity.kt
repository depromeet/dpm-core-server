package core.entity.coffeeChat.setting

import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import java.time.DayOfWeek
import java.time.Instant

/**
 * 가능한 시간 한 줄. 설정 화면의 한 줄을 그대로 한 행으로 저장한다.
 *
 * - 줄은 [CoffeeChatSettingEntity] 한 행(회원·기수)에 딸린다. 설정 행이 지워지면 DB 외래키(ON DELETE CASCADE)가 함께 지운다.
 * - 요일은 한 줄에 여러 개라 비트로 모아 둔다(MONDAY = 1, TUESDAY = 2, WEDNESDAY = 4 … SUNDAY = 64).
 * - 시각은 KST 벽시계 기준 자정부터의 분이다. 정수라서 DB·드라이버 시간대 변환을 타지 않는다. 끝 시각만 1440(24:00)까지 간다.
 * - 줄은 수정하지 않고 전부 지운 뒤 다시 넣는다. 화면 순서는 sort_order 로 보존한다.
 */
@Entity
@Table(
    name = "coffee_chat_available_times",
    indexes = [
        Index(name = "idx_coffee_chat_available_times_setting", columnList = "coffee_chat_setting_id, sort_order"),
    ],
)
class CoffeeChatAvailableTimeEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_available_time_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "coffee_chat_setting_id", nullable = false, updatable = false)
    val settingId: Long,
    @Column(name = "sort_order", nullable = false, updatable = false)
    val sortOrder: Int,
    @Column(name = "days_of_week_mask", nullable = false, updatable = false)
    val daysOfWeekMask: Int,
    @Column(name = "start_minute", nullable = false, updatable = false)
    val startMinute: Int,
    @Column(name = "end_minute", nullable = false, updatable = false)
    val endMinute: Int,
    @Column(name = "memo", length = 255, updatable = false)
    val memo: String? = null,
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null,
) {
    fun toDomain(): CoffeeChatAvailableTime = restore(daysOfWeekMask, startMinute, endMinute, memo)

    companion object {
        /** 저장된 컬럼 값을 도메인 줄로 되돌린다. JPA 를 거치지 않고 읽은 행(jOOQ)도 같은 변환을 쓴다. */
        fun restore(
            daysOfWeekMask: Int,
            startMinute: Int,
            endMinute: Int,
            memo: String?,
        ): CoffeeChatAvailableTime =
            CoffeeChatAvailableTime.restore(
                daysOfWeek = DayOfWeek.values().filter { daysOfWeekMask and bitOf(it) != 0 }.toSet(),
                startMinute = startMinute,
                endMinute = endMinute,
                memo = memo,
            )

        fun from(
            settingId: Long,
            sortOrder: Int,
            domain: CoffeeChatAvailableTime,
        ): CoffeeChatAvailableTimeEntity =
            CoffeeChatAvailableTimeEntity(
                settingId = settingId,
                sortOrder = sortOrder,
                daysOfWeekMask = domain.daysOfWeek.fold(0) { mask, day -> mask or bitOf(day) },
                startMinute = domain.startMinute,
                endMinute = domain.endMinute,
                memo = domain.memo,
            )

        /** ISO 요일 순서(MONDAY = 1 … SUNDAY = 7)에서 1 을 뺀 자리의 비트. */
        private fun bitOf(day: DayOfWeek): Int = 1 shl (day.value - 1)
    }
}
