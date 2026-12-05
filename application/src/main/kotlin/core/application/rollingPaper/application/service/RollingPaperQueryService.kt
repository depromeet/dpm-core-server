package core.application.rollingPaper.application.service

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.MyReceivedRollingPaperItem
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyRollingPaperResponse
import core.application.rollingPaper.presentation.response.MySentRollingPaperItem
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientInfo
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.text.Collator
import java.time.Clock
import java.util.Locale

@Service
class RollingPaperQueryService(
    private val eventProperties: RollingPaperEventProperties,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val recipientPersistencePort: RollingPaperRecipientPersistencePort,
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val participantAssembler: RollingPaperParticipantAssembler,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val clock: Clock,
) {
    /**
     * 이벤트 기간·상태. status 는 저장하지 않고 요청 시점 서버 시각으로 계산한다([start, end) 구간).
     * now 를 한 번만 구해 status 계산과 serverNow 응답에 같은 값을 쓴다(경계 순간에 둘이 어긋나지 않도록).
     */
    fun getEvent(): RollingPaperEventResponse {
        val now = clock.instant()
        val period = eventProperties.period
        return RollingPaperEventResponse(
            startAt = period.startAt,
            endAt = period.endAt,
            status = period.statusAt(now),
            serverNow = now,
        )
    }

    /**
     * 받는 사람 목록. 현재 기수 롤페 대상 회원(본인 제외)을 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순으로 준다(팀 미배정은 맨 뒤).
     * 검색·팀/파트 다중 필터는 FE.
     * alreadyWritten 은 '내가 쓴 수신자 id 집합'을 한 번 조회해 계산한다(수신자별 개별 조회 N+1 방지).
     * myTeamNumber 는 로그인 회원의 현재 기수 팀('내 팀만 보기'용), 없으면 null.
     */
    @Transactional(readOnly = true)
    fun getRecipients(memberId: MemberId): RollingPaperRecipientsResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val myTeamNumber = recipientPersistencePort.findTeamNumber(memberId, cohortId)
        // alreadyWritten 은 '내 참여자가 쓴 글의 받는 회원 id 집합'. 내 참여자 행이 없으면(아직 아무것도 안 씀) 빈 집합.
        // 조회라 참여자 행을 만들지 않으려고 find(생성 금지)를 쓴다.
        val writtenReceiverIds =
            currentMemberResolver.find(memberId)
                ?.let { rollingPaperPersistencePort.findWrittenReceiverMemberIds(it.id!!.value) }
                ?: emptySet()
        val recipients =
            recipientPersistencePort.findRecipients(cohortId)
                .asSequence()
                .filter { it.memberId != memberId.value }
                .sortedWith(RECIPIENT_ORDER)
                .map {
                    RollingPaperRecipientInfo(
                        memberId = it.memberId,
                        name = it.name,
                        teamNumber = it.teamNumber,
                        part = it.part,
                        alreadyWritten = it.memberId in writtenReceiverIds,
                    )
                }
                .toList()
        return RollingPaperRecipientsResponse(myTeamNumber = myTeamNumber, recipients = recipients)
    }

    /**
     * 내 롤링페이퍼 요약(02·홈 뱃지·디퍼 홈 분기). isDeeper 는 참여자 행과 무관하게 isRecipient 로 계산한다.
     * 참여자 행이 없으면(아직 주고받은 적 없음) 숫자는 모두 0. find 만 써서 조회가 참여자를 만들지 않는다.
     */
    @Transactional(readOnly = true)
    fun getMyRollingPaper(memberId: MemberId): MyRollingPaperResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val isDeeper = recipientPersistencePort.isRecipient(memberId, cohortId)
        val name = memberQueryUseCase.getMemberById(memberId).name
        val participantId = currentMemberResolver.find(memberId)?.id?.value
        val receivedCount = participantId?.let { rollingPaperPersistencePort.countReceived(it, cohortId.value) } ?: 0
        val sentCount = participantId?.let { rollingPaperPersistencePort.countSent(it, cohortId.value) } ?: 0
        val newCount = participantId?.let { rollingPaperPersistencePort.countNewReceived(it, cohortId.value) } ?: 0
        return MyRollingPaperResponse(
            isDeeper = isDeeper,
            name = name,
            receivedCount = receivedCount,
            sentCount = sentCount,
            newCount = newCount,
        )
    }

    /**
     * 받은 롤페 목록(B3 받은 탭, 07-2 상세). 최신순·현재 기수·숨김 제외. 내가 받은 글이라 PRIVATE 도 전부 보인다.
     * 보낸 사람 표시는 상대 참여자 id 를 모아 조립기로 한 번에 만든다(N+1 금지).
     * canReply = 이벤트 진행 중(OPEN) && 보낸 사람 reachable. 작성(writeReply)이 OPEN 에만 되므로 기간도 함께 본다(기간 밖이면 버튼 숨김).
     */
    @Transactional(readOnly = true)
    fun getMyReceived(memberId: MemberId): MyReceivedRollingPapersResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val open = eventProperties.period.isOpenAt(clock.instant())
        val participant = currentMemberResolver.find(memberId) ?: return MyReceivedRollingPapersResponse(emptyList())
        val papers = rollingPaperPersistencePort.findReceived(participant.id!!.value, cohortId.value)
        val senders = participantAssembler.assemble(papers.map { it.senderId }.toSet(), cohortId, cohort)
        val items =
            papers.map { paper ->
                val sender = senders.getValue(paper.senderId)
                MyReceivedRollingPaperItem(
                    rollingPaperId = paper.id!!.value,
                    sender = sender,
                    content = paper.content,
                    stationery = paper.stationery,
                    visibility = paper.visibility,
                    isNew = paper.readAt == null,
                    canReply = open && !sender.unknown,
                    createdAt = requireNotNull(paper.createdAt),
                )
            }
        return MyReceivedRollingPapersResponse(items)
    }

    /** 보낸 롤페 목록(B3 보낸 탭). 최신순·현재 기수·숨김 제외. 받는 사람 표시는 조립기로 한 번에. 읽음 여부는 노출하지 않는다. */
    @Transactional(readOnly = true)
    fun getMySent(memberId: MemberId): MySentRollingPapersResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val participant = currentMemberResolver.find(memberId) ?: return MySentRollingPapersResponse(emptyList())
        val papers = rollingPaperPersistencePort.findSent(participant.id!!.value, cohortId.value)
        val receivers = participantAssembler.assemble(papers.map { it.receiverId }.toSet(), cohortId, cohort)
        val items =
            papers.map { paper ->
                MySentRollingPaperItem(
                    rollingPaperId = paper.id!!.value,
                    receiver = receivers.getValue(paper.receiverId),
                    content = paper.content,
                    stationery = paper.stationery,
                    visibility = paper.visibility,
                    createdAt = requireNotNull(paper.createdAt),
                )
            }
        return MySentRollingPapersResponse(items)
    }

    private companion object {
        /**
         * 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순 → 동명이인은 memberId 로 안정 정렬.
         * 팀 미배정(teamNumber == null)은 맨 뒤로 보내고, 그 안에서도 이름 가나다순. 이름 정렬은 DB collation 과 무관하게 한국어 Collator 를 쓴다.
         */
        private val RECIPIENT_ORDER: Comparator<RollingPaperRecipient> =
            compareBy<RollingPaperRecipient, Int?>(nullsLast()) { it.teamNumber }
                .thenBy(Collator.getInstance(Locale.KOREAN), RollingPaperRecipient::name)
                .thenBy(RollingPaperRecipient::memberId)
    }
}
