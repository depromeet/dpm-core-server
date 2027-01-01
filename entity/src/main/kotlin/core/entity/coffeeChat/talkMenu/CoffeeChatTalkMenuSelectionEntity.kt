package core.entity.coffeeChat.talkMenu

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 약속(확정된 커피챗 신청)에서 참여자 한 명이 고른 토크 메뉴 한 개. 고른 메뉴만 행으로 남고, 선택을 풀면 행을 지운다.
 * 읽기와 쓰기는 jOOQ 로 하며 이 엔티티는 스키마 선언·검증과 jOOQ 클래스 생성에 쓴다.
 *
 * 운영 DB 에는 coffee_chat_request_id 에 신청 테이블, coffee_chat_talk_menu_id 에 메뉴 테이블 외래키가 걸려 있다
 * (둘 다 ON DELETE CASCADE 아님). 신청을 지울 때는 애플리케이션이 선택 기록을 먼저 지운다.
 * member_id 는 그 신청의 두 당사자 중 한 명이라 회원 외래키를 따로 걸지 않는다(신청의 회차 테이블과 같은 방식).
 */
@Entity
@Table(
    name = "coffee_chat_talk_menu_selections",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_talk_menu_selections_request_member_menu",
            columnNames = ["coffee_chat_request_id", "member_id", "coffee_chat_talk_menu_id"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_coffee_chat_talk_menu_selections_menu",
            columnList = "coffee_chat_talk_menu_id",
        ),
    ],
)
class CoffeeChatTalkMenuSelectionEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_talk_menu_selection_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "coffee_chat_request_id", nullable = false, updatable = false)
    val requestId: Long,
    @Column(name = "member_id", nullable = false, updatable = false)
    val memberId: Long,
    @Column(name = "coffee_chat_talk_menu_id", nullable = false, updatable = false)
    val menuId: Long,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
)
