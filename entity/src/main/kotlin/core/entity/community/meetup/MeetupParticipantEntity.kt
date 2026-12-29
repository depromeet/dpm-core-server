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
 * UNIQUE (meetup_id, member_id, canceled_at) 로 **재참여 허용** 정책을 구현.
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
