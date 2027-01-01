package core.entity.coffeeChat.setting

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.Instant

/**
 * 회원·기수당 한 행. 커피챗을 열어 두었는지만 담고, 가능한 시간 줄은 [CoffeeChatAvailableTimeEntity] 에 둔다.
 *
 * 새 기수에서는 새 행에서 시작하고 이전 기수 행은 그대로 남는다.
 * 회원 행이 영구 삭제되면 DB 외래키(ON DELETE CASCADE)가 이 행과 딸린 가능한 시간 줄을 함께 지운다.
 * 레포 관례대로 연관 매핑 없이 ID 컬럼만 둔다.
 */
@Entity
@Table(
    name = "coffee_chat_settings",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_coffee_chat_settings_member_cohort", columnNames = ["member_id", "cohort_id"]),
    ],
)
class CoffeeChatSettingEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_setting_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "member_id", nullable = false, updatable = false)
    val memberId: Long,
    @Column(name = "cohort_id", nullable = false, updatable = false)
    val cohortId: Long,
    @Column(name = "is_open", nullable = false)
    var isOpen: Boolean,
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null,
    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant? = null,
)
