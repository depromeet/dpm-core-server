package core.entity.coffeeChat.request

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
 * 커피챗 신청 한 건. 읽기와 쓰기는 모두 jOOQ 로 하므로 이 엔티티는 스키마 선언·검증(ddl-auto validate)과
 * jOOQ 클래스 생성에 쓴다. 유니크와 인덱스는 마이그레이션 SQL 과 같게 선언해 통합 테스트(ddl-auto=create)에서도 재현한다.
 *
 * 레포 관례대로 연관 매핑 없이 ID 컬럼만 둔다. 운영 DB 에는 신청자·상대 컬럼에 members 외래키가 걸려 있지만
 * ON DELETE CASCADE 는 아니다. 회원을 영구 삭제할 때는 애플리케이션이 그 회원의 신청과 회차를 먼저 지운다.
 * 일정 제안은 [CoffeeChatRequestRoundEntity] 에 회차별로 쌓고, 여기에는 지금 응답을 기다리는 회차의 번호와 기한만 둔다.
 *
 * 응답 결과도 이 행에 남긴다. 받은 회원의 최초 열람 시각, 확정된 약속의 시작 시각, 거절 사유다.
 * 거절 사유 두 컬럼은 저장만 하고 애플리케이션이 다시 읽지 않는다.
 */
@Entity
@Table(
    name = "coffee_chat_requests",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_coffee_chat_requests_requester_request_key",
            columnNames = ["requester_member_id", "request_key"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_coffee_chat_requests_requester_status_receiver",
            columnList = "requester_member_id, status, receiver_member_id",
        ),
        Index(
            name = "idx_coffee_chat_requests_receiver_cohort_status",
            columnList = "receiver_member_id, cohort_id, status",
        ),
        Index(
            name = "idx_coffee_chat_requests_requester_confirmed_start",
            columnList = "requester_member_id, confirmed_start_at",
        ),
        Index(
            name = "idx_coffee_chat_requests_receiver_confirmed_start",
            columnList = "receiver_member_id, confirmed_start_at",
        ),
        Index(
            name = "idx_coffee_chat_requests_status_response_due",
            columnList = "status, response_due_at",
        ),
        Index(
            name = "idx_coffee_chat_requests_status_confirmed_start",
            columnList = "status, confirmed_start_at",
        ),
    ],
)
class CoffeeChatRequestEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_request_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "cohort_id", nullable = false, updatable = false)
    val cohortId: Long,
    @Column(name = "requester_member_id", nullable = false, updatable = false)
    val requesterMemberId: Long,
    @Column(name = "requester_is_test_account", nullable = false, updatable = false)
    val requesterIsTestAccount: Boolean,
    @Column(name = "receiver_member_id", nullable = false, updatable = false)
    val receiverMemberId: Long,
    @Column(name = "status", nullable = false, length = 30)
    val status: String,
    @Column(name = "status_changed_at", nullable = false)
    val statusChangedAt: Instant,
    @Column(name = "story", nullable = false, length = 300)
    val story: String,
    @Column(name = "place_name", nullable = false, length = 100)
    val placeName: String,
    @Column(name = "place_address", nullable = false, length = 255)
    val placeAddress: String,
    @Column(name = "place_map_url", nullable = false, length = 1000)
    val placeMapUrl: String,
    @Column(name = "open_chat_url", nullable = false, length = 255)
    val openChatUrl: String,
    @Column(name = "current_round_no", nullable = false)
    val currentRoundNo: Int,
    @Column(name = "response_due_at", nullable = false)
    val responseDueAt: Instant,
    @Column(name = "request_key", nullable = true, length = 36, updatable = false)
    val requestKey: String? = null,
    @Column(name = "requested_at", nullable = false, updatable = false)
    val requestedAt: Instant,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
    @Column(name = "first_viewed_at", nullable = true)
    val firstViewedAt: Instant? = null,
    @Column(name = "confirmed_start_at", nullable = true)
    val confirmedStartAt: Instant? = null,
    @Column(name = "reject_reason", nullable = true, length = 30)
    val rejectReason: String? = null,
    @Column(name = "reject_reason_detail", nullable = true, length = 300)
    val rejectReasonDetail: String? = null,
)
