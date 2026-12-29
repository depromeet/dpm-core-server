package core.entity.coffeeChat.talkMenu

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 기수별 토크 메뉴 한 개. 읽기와 쓰기는 모두 jOOQ 로 하므로 이 엔티티는 스키마 선언·검증(ddl-auto validate)과
 * jOOQ 클래스 생성에 쓴다. 유니크는 마이그레이션 SQL 과 같게 선언해 통합 테스트(ddl-auto=create)에서도 재현한다.
 *
 * display_order 가 NULL 이면 세트에서 내려간 메뉴다. 행은 지우지 않는다(선택 기록이 이 행을 가리킨다).
 * 유니크 (cohort_id, display_order) 는 NULL 끼리 겹치지 않으므로, 한 기수의 한 자리에는 올라와 있는 메뉴가 하나뿐이고
 * 내려간 메뉴는 몇 개든 둘 수 있다. cohort_id 는 레포 관례대로 물리 외래키 없이 ID 만 둔다.
 */
@Entity
@Table(
    name = "coffee_chat_talk_menus",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_talk_menus_cohort_order",
            columnNames = ["cohort_id", "display_order"],
        ),
    ],
)
class CoffeeChatTalkMenuEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_talk_menu_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "cohort_id", nullable = false, updatable = false)
    val cohortId: Long,
    @Column(name = "content", nullable = false, length = 100, updatable = false)
    val content: String,
    @Column(name = "display_order", nullable = true)
    val displayOrder: Int? = null,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
)
