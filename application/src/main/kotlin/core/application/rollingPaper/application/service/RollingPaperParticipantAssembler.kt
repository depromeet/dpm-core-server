package core.application.rollingPaper.application.service

import core.application.rollingPaper.presentation.response.RollingPaperParticipantResponse
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.member.aggregate.Member
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.service.ParticipantReachability
import core.domain.rollingPaper.vo.RollingPaperMemberId
import org.springframework.stereotype.Component

/**
 * 롤링페이퍼 사람(참여자) 표시 정보 조립기. 받은·보낸 목록(#768), 디퍼 페이지·초대장(#769)이 공용으로 쓴다.
 *
 * 롤페 한 장마다 조회하지 않고 id 집합으로 **묶음 조회만** 한다(N+1 금지, 수와 무관하게 쿼리 고정):
 * 회원 1회 → 디퍼 판정+팀 1회 → (참여자 경로면 참여자 1회·외부인 1회). 디퍼 여부는 `containsKey` 로 판단한다
 * (팀 미배정 디퍼는 값만 null, 키는 존재). reachable 판정은 작성 검증과 같은 [ParticipantReachability] 를 쓴다.
 * 표시 규칙은 [memberDisplay]·[externalDisplay] 한 곳에만 두어 [assemble]·[assembleByMemberIds] 가 공유한다.
 * 기수 표시 번호([cohort])는 호출 측이 이미 구한 활성 기수 값을 넘겨받는다(중복 조회 방지).
 */
@Component
class RollingPaperParticipantAssembler(
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val externalMemberPersistencePort: ExternalMemberPersistencePort,
    private val recipientPersistencePort: RollingPaperRecipientPersistencePort,
) {
    /** 참여자 id 집합 → 표시 정보(보낸/받는 사람. 회원·외부인 섞여 있을 수 있다). */
    fun assemble(
        participantIds: Set<RollingPaperMemberId>,
        cohortId: CohortId,
        cohort: Int?,
    ): Map<RollingPaperMemberId, RollingPaperParticipantResponse> {
        if (participantIds.isEmpty()) return emptyMap()

        val participants = rollingPaperMemberPersistencePort.findByIds(participantIds).associateBy { it.id!! }
        val memberIds = participants.values.mapNotNull { it.memberId?.value }.toSet()
        val externalIds = participants.values.mapNotNull { it.externalMemberId }.toSet()

        val members = loadMembers(memberIds)
        val deeperTeams = recipientPersistencePort.findDeeperTeamNumbers(memberIds, cohortId)
        val externals = externalMemberPersistencePort.findByIds(externalIds).associateBy { it.id!!.value }

        return participantIds.associateWith { participantId ->
            val participant =
                participants[participantId] ?: return@associateWith RollingPaperParticipantResponse.unknown()
            participant.memberId?.let { return@associateWith memberDisplay(it.value, members, deeperTeams, cohort) }
            participant.externalMemberId?.let { return@associateWith externalDisplay(externals[it.value]) }
            RollingPaperParticipantResponse.unknown()
        }
    }

    /**
     * 회원 id 집합 → 표시 정보. 참여자 행이 없어도(받은 롤페가 없는 디퍼 등) 회원만으로 만든다(04 주인용).
     * 외부인은 회원 id 가 없어 이 경로로 오지 않는다.
     */
    fun assembleByMemberIds(
        memberIds: Set<Long>,
        cohortId: CohortId,
        cohort: Int?,
    ): Map<Long, RollingPaperParticipantResponse> {
        if (memberIds.isEmpty()) return emptyMap()
        val members = loadMembers(memberIds)
        val deeperTeams = recipientPersistencePort.findDeeperTeamNumbers(memberIds, cohortId)
        return memberIds.associateWith { memberDisplay(it, members, deeperTeams, cohort) }
    }

    private fun loadMembers(memberIds: Set<Long>): Map<Long, Member> =
        if (memberIds.isEmpty()) {
            emptyMap()
        } else {
            memberQueryUseCase.getMembersByIds(memberIds.map { MemberId(it) }).associateBy { it.id!!.value }
        }

    /** 회원 표시 규칙(디퍼/비디퍼/탈퇴·삭제). [assemble]·[assembleByMemberIds] 공용. */
    private fun memberDisplay(
        memberId: Long,
        members: Map<Long, Member>,
        deeperTeams: Map<Long, Int?>,
        cohort: Int?,
    ): RollingPaperParticipantResponse {
        val member = members[memberId]
        if (!ParticipantReachability.isReachable(member)) return RollingPaperParticipantResponse.unknown()
        // 디퍼는 반드시 키 존재(팀 미배정이면 값만 null) → containsKey 로 판단.
        if (deeperTeams.containsKey(memberId)) {
            return RollingPaperParticipantResponse(
                name = member!!.name,
                memberId = memberId,
                isDeeper = true,
                unknown = false,
                cohort = cohort,
                teamNumber = deeperTeams[memberId],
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

    /** 외부인 표시 규칙(이름만, 삭제면 unknown). */
    private fun externalDisplay(external: ExternalMember?): RollingPaperParticipantResponse {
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
}
