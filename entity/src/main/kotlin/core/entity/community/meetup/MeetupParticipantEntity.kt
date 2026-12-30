package core.entity.community.meetup

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.LocalDateTime

/**
 * 모임 참여자 JPA 엔티티 (table: community_meetup_participants).
 *
 * **활성 중복 참여 금지는 DB 측 generated column `canceled_at_bucket` 기반 UNIQUE** 로 처리한다.
 * MySQL UNIQUE 는 NULL != NULL 이라 `(meetup_id, member_id, canceled_at)` 만으로는
 * `canceled_at = NULL` 활성 참여가 여러 건 저장되는 걸 막지 못한다.
 * 실제 유니크 정의는 `db/pending/2612282258_community_meetup_create.sql` 참조.
 *
 * 여기 @UniqueConstraint 은 **엔티티가 활성 중복을 만들지 않겠다는 선언용**이며, DB 측 실제 제약과는 정의가 다르다
 * (Hibernate ddl-auto 가 validate/update 일 때 DDL 을 자동 생성하지 않도록 이 테이블은 마이그레이션 SQL 로만 관리).
 *
 * 물리 FK 는 두지 않는다(레포 관례).
 */
@Entity
@Table(
    name = "community_meetup_participants",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_meetup_participant_active",
            columnNames = ["community_meetup_id", "member_id", "canceled_at"],
        ),
    ],
    indexes = [
        Index(name = "idx_participant_meetup", columnList = "community_meetup_id, canceled_at"),
        Index(name = "idx_participant_member", columnList = "member_id, canceled_at"),
    ],
)
class MeetupParticipantEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "community_meetup_participant_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "community_meetup_id", nullable = false)
    val meetupId: Long,
    @Column(name = "member_id", nullable = false)
    val memberId: Long,
    @Column(name = "joined_at", nullable = false)
    val joinedAt: LocalDateTime,
    @Column(name = "canceled_at", nullable = true)
    val canceledAt: LocalDateTime? = null,
)
