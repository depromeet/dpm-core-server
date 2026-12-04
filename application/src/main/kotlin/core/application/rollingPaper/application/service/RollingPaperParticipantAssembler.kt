package core.application.rollingPaper.application.service

import core.application.rollingPaper.presentation.response.RollingPaperParticipantResponse
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.member.aggregate.Member
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.service.ParticipantReachability
import core.domain.rollingPaper.vo.RollingPaperMemberId
import org.springframework.stereotype.Component

/**
 * 롤링페이퍼 사람(참여자) 표시 정보 조립기. 받은·보낸 목록(#768)과 디퍼 페이지(#769)가 공용으로 쓴다.
 *
 * 롤페 한 장마다 조회하지 않고, 상대 참여자 id 집합을 받아 **묶음 조회만** 한다(N+1 금지, 롤페 수와 무관하게 쿼리 고정):
 * 참여자 1회 → 회원 1회 → 디퍼 판정+팀 1회 → 외부인 1회. 디퍼 여부는 `containsKey` 로 판단한다
 * (팀 미배정 디퍼는 값만 null, 키는 존재). reachable 판정은 작성 검증과 같은 [ParticipantReachability] 를 쓴다.
 * 기수 표시 번호([cohort])는 호출 측이 이미 구한 활성 기수 값을 넘겨받아(중복 조회 방지) 디퍼 카드에 넣는다.
 */
@Component
class RollingPaperParticipantAssembler(
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val externalMemberPersistencePort: ExternalMemberPersistencePort,
    private val recipientPersistencePort: RollingPaperRecipientPersistencePort,
) {
    fun assemble(
        participantIds: Set<RollingPaperMemberId>,
        cohortId: CohortId,
        cohort: Int?,
    ): Map<RollingPaperMemberId, RollingPaperParticipantResponse> {
        if (participantIds.isEmpty()) return emptyMap()

        val participants = rollingPaperMemberPersistencePort.findByIds(participantIds).associateBy { it.id!! }
        val memberIds = participants.values.mapNotNull { it.memberId?.value }.toSet()
        val externalIds = participants.values.mapNotNull { it.externalMemberId }.toSet()

        val members =
            if (memberIds.isEmpty()) {
                emptyMap()
            } else {
                memberQueryUseCase.getMembersByIds(memberIds.map { MemberId(it) }).associateBy { it.id!!.value }
            }
        val deeperTeams = recipientPersistencePort.findDeeperTeamNumbers(memberIds, cohortId)
        val externals = externalMemberPersistencePort.findByIds(externalIds).associateBy { it.id!!.value }

        return participantIds.associateWith { participantId ->
            val participant =
                participants[participantId] ?: return@associateWith RollingPaperParticipantResponse.unknown()
            displayOf(participant, members, deeperTeams, externals, cohort)
        }
    }

    private fun displayOf(
        participant: RollingPaperMember,
        members: Map<Long, Member>,
        deeperTeams: Map<Long, Int?>,
        externals: Map<Long, ExternalMember>,
        cohort: Int?,
    ): RollingPaperParticipantResponse {
        participant.memberId?.let { memberId ->
            val member = members[memberId.value]
            if (!ParticipantReachability.isReachable(member)) return RollingPaperParticipantResponse.unknown()
            // 디퍼는 반드시 키 존재(팀 미배정이면 값만 null) → containsKey 로 판단.
            if (deeperTeams.containsKey(memberId.value)) {
                return RollingPaperParticipantResponse(
                    name = member!!.name,
                    memberId = memberId.value,
                    isDeeper = true,
                    unknown = false,
                    cohort = cohort,
                    teamNumber = deeperTeams[memberId.value],
                    part = member.part,
                )
            }
            return RollingPaperParticipantResponse(
                name = member!!.name,
                memberId = null,
                isDeeper = false,
                unknown = false,
                cohort = null,
                teamNumber = null,
                part = null,
            )
        }
        participant.externalMemberId?.let { externalMemberId ->
            val external = externals[externalMemberId.value]
            if (!ParticipantReachability.isReachable(external)) return RollingPaperParticipantResponse.unknown()
            return RollingPaperParticipantResponse(
                name = external!!.name,
                memberId = null,
                isDeeper = false,
                unknown = false,
                cohort = null,
                teamNumber = null,
                part = null,
            )
        }
        return RollingPaperParticipantResponse.unknown()
    }
}
