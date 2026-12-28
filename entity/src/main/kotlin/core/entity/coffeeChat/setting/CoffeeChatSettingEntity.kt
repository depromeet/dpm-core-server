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

/** 회원당 한 행. 커피챗을 열어 두었는지만 담고, 가능한 시간 줄은 [CoffeeChatAvailableTimeEntity] 에 둔다. */
@Entity
@Table(
    name = "coffee_chat_settings",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_coffee_chat_settings_member", columnNames = ["member_id"]),
    ],
)
class CoffeeChatSettingEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_setting_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "member_id", nullable = false, updatable = false)
    val memberId: Long,
    @Column(name = "is_open", nullable = false)
    var isOpen: Boolean,
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null,
    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant? = null,
)
