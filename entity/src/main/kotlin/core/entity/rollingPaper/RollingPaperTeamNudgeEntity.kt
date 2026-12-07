package core.entity.rollingPaper

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 롤링페이퍼 팀 격려 푸시 발송 기록(#773). 팀당 이벤트 기간 1회만 보내도록 UNIQUE(team_id) 로 막는다.
 * 기록은 jOOQ INSERT IGNORE(onDuplicateKeyIgnore)로 저장하므로 이 엔티티는 스키마 선언·검증(ddl-auto validate)용이다.
 * 물리 FK 는 걸지 않는다(레포 관례). team_id 는 teams.team_id 논리 참조다.
 */
@Entity
@Table(
    name = "rolling_paper_team_nudges",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_rolling_paper_team_nudges_team", columnNames = ["team_id"]),
    ],
)
class RollingPaperTeamNudgeEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rolling_paper_team_nudge_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "team_id", nullable = false)
    val teamId: Long,
    @Column(name = "sent_at", nullable = false)
    val sentAt: Instant,
)
