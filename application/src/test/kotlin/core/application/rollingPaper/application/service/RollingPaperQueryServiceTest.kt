package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.port.outbound.query.CohortTeamQueryModel
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperEventStatus
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperGiftId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperQueryServiceTest {
    private val cohort = 19L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val properties =
        RollingPaperEventProperties(
            OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
            OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
        )

    private fun service(
        now: Instant = Instant.parse("2026-12-22T10:00:00Z"),
        recipients: List<RollingPaperRecipient> = emptyList(),
        writtenReceiverIds: Set<Long> = emptySet(),
        myTeamNumber: Int? = null,
        myParticipantExists: Boolean = true,
        isDeeper: Boolean = true,
        receivedCount: Int = 0,
        sentCount: Int = 0,
        newCount: Int = 0,
        memberName: String = "나",
        receivedPapers: List<RollingPaper> = emptyList(),
        repliedOriginIds: Set<Long> = emptySet(),
        sentGifts: List<RollingPaperGift> = emptyList(),
        assembleParticipants: List<RollingPaperMember> = emptyList(),
        assembleMembers: List<Member> = emptyList(),
        deeperTeams: Map<Long, Int?> = emptyMap(),
        inviteOwner: RollingPaperMember? = null,
        externalMembers: List<ExternalMember> = emptyList(),
    ): RollingPaperQueryService {
        val memberPort = FakeMemberPort(myParticipantExists, assembleParticipants, inviteOwner)
        val recipientPort = FakeRecipientPort(recipients, myTeamNumber, cohort, isDeeper, deeperTeams)
        val memberQuery = FakeMemberQuery(memberName, assembleMembers)
        val externalPort = FakeExternalPort(externalMembers)
        val assembler = RollingPaperParticipantAssembler(memberPort, memberQuery, externalPort, recipientPort)
        val teams = mock(CohortPersistencePort::class.java)
        `when`(teams.findTeamsByCohortId(CohortId(cohort))).thenReturn(
            listOf(CohortTeamQueryModel(31, 1), CohortTeamQueryModel(42, 8, "운영진팀"), CohortTeamQueryModel(43, 9, "코어팀")),
        )
        return RollingPaperQueryService(
            cohortTeams = teams,
            eventProperties = properties,
            cohortQueryUseCase = FakeCohortQueryUseCase(cohort),
            recipientPersistencePort = recipientPort,
            rollingPaperPersistencePort =
                FakeWrittenReceiverPort(writtenReceiverIds, receivedCount, sentCount, newCount, receivedPapers, repliedOriginIds),
            rollingPaperGiftPersistencePort = FakeGiftPort(sentGifts),
            currentMemberResolver = CurrentRollingPaperMemberResolver(memberPort),
            participantAssembler = assembler,
            rollingPaperMemberPersistencePort = memberPort,
            externalMemberPersistencePort = externalPort,
            memberQueryUseCase = memberQuery,
            clock = MutableClock(now),
        )
    }

    // --- 이벤트 ---

    @Test
    fun `받는 사람이 없어도 현재 기수의 일반팀과 운영진 코어 필터를 제공한다`() {
        val response = service().getRecipients(MemberId(1))
        assertThat(response.teams.map { it.number }).containsExactly(1, 8, 9)
        assertThat(response.teams.map { it.displayName }).containsExactly("1팀", "운영진팀", "코어팀")
        assertThat(response.recipients).isEmpty()
        assertThat(response.myTeamNumber).isNull()
    }

    @Test
    fun `이벤트 상태를 시작 직전·시작 정각·종료 직전·종료 정각 경계로 계산한다`() {
        assertThat(service(start.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.BEFORE)
        assertThat(service(start).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end).getEvent().status).isEqualTo(RollingPaperEventStatus.CLOSED)
    }

    @Test
    fun `startAt endAt 은 기간 값이고 serverNow 는 요청 시점 서버 시각과 같다`() {
        val now = Instant.parse("2026-12-22T10:00:00Z")

        val response = service(now).getEvent()

        assertThat(response.startAt).isEqualTo(start)
        assertThat(response.endAt).isEqualTo(end)
        assertThat(response.serverNow).isEqualTo(now)
    }

    // --- 내 요약 ---

    @Test
    fun `내 요약은 isDeeper·이름·개수를 주고 참여자 행이 없으면 개수는 0 이다`() {
        val mine = service(isDeeper = true, receivedCount = 2, sentCount = 1, newCount = 1, memberName = "홍길동").getMyRollingPaper(MemberId(1))
        assertThat(mine.isDeeper).isTrue()
        assertThat(mine.name).isEqualTo("홍길동")
        assertThat(mine.receivedCount).isEqualTo(2)
        assertThat(mine.sentCount).isEqualTo(1)
        assertThat(mine.newCount).isEqualTo(1)

        val none = service(myParticipantExists = false, isDeeper = false, receivedCount = 99, newCount = 9).getMyRollingPaper(MemberId(1))
        assertThat(none.isDeeper).isFalse()
        assertThat(none.receivedCount).isZero()
        assertThat(none.sentCount).isZero()
        assertThat(none.newCount).isZero()
    }

    @Test
    fun `내 요약 isExternal 은 회원이면 false 외부인이면 true 다`() {
        val member = service(memberName = "회원").getMyRollingPaper(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(member.isExternal).isFalse()

        val external =
            service(
                externalMembers = listOf(ExternalMember(id = ExternalMemberId(7), provider = OAuthProvider.KAKAO, externalId = "k7", name = "외부인7")),
            ).getMyRollingPaper(RollingPaperPrincipal.External(ExternalMemberId(7)))
        assertThat(external.isExternal).isTrue()
        assertThat(external.isDeeper).isFalse()
        assertThat(external.name).isEqualTo("외부인7")
    }

    @Test
    fun `참여자 행이 없으면 받은·보낸 목록은 빈 목록이다`() {
        assertThat(service(myParticipantExists = false).getMyReceived(RollingPaperPrincipal.Member(MemberId(1))).rollingPapers).isEmpty()
        assertThat(service(myParticipantExists = false).getMySent(RollingPaperPrincipal.Member(MemberId(1))).rollingPapers).isEmpty()
    }

    @Test
    fun `받은 목록 canReply 는 OPEN 이고 보낸이가 reachable 일 때만 true 다`() {
        // 601=디퍼(회원10)가 보냄, 602=탈퇴 회원(11)이 보냄. 내 참여자 id=1(회원1).
        val papers = listOf(receivedPaper(601, senderParticipant = 501), receivedPaper(602, senderParticipant = 502))
        val participants = listOf(assembleParticipant(501, 10), assembleParticipant(502, 11))
        val membersForAssemble = listOf(assembleMember(10), assembleMember(11, MemberStatus.WITHDRAWN))
        val deeperTeams = mapOf(10L to 1)

        val openResponse =
            service(receivedPapers = papers, assembleParticipants = participants, assembleMembers = membersForAssemble, deeperTeams = deeperTeams)
                .getMyReceived(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 601L }.sender.isDeeper).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 601L }.canReply).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 602L }.sender.unknown).isTrue()
        assertThat(openResponse.rollingPapers.single { it.rollingPaperId == 602L }.canReply).isFalse()

        // CLOSED 시점(now=end)에는 reachable 여도 전부 false
        val closedResponse =
            service(now = end, receivedPapers = papers, assembleParticipants = participants, assembleMembers = membersForAssemble, deeperTeams = deeperTeams)
                .getMyReceived(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(closedResponse.rollingPapers).allMatch { !it.canReply }
    }

    @Test
    fun `받은 목록 isReply 는 답장(replyToId 있음)이면 true 없으면 false 다`() {
        val papers = listOf(receivedPaper(601, senderParticipant = 501), receivedPaper(602, senderParticipant = 501, replyTo = 500))
        val participants = listOf(assembleParticipant(501, 10))
        val membersForAssemble = listOf(assembleMember(10))

        val response =
            service(
                receivedPapers = papers,
                assembleParticipants = participants,
                assembleMembers = membersForAssemble,
                deeperTeams = mapOf(10L to 1),
            ).getMyReceived(RollingPaperPrincipal.Member(MemberId(1)))

        assertThat(response.rollingPapers.single { it.rollingPaperId == 601L }.isReply).isFalse()
        assertThat(response.rollingPapers.single { it.rollingPaperId == 602L }.isReply).isTrue()
    }

    @Test
    fun `받은 목록 v2 hasReplied 는 내가 답장한 글이면 true 아니면 false 이고 fromGift 는 항상 false 다`() {
        val papers = listOf(receivedPaper(601, senderParticipant = 501), receivedPaper(602, senderParticipant = 501))
        val participants = listOf(assembleParticipant(501, 10))
        val membersForAssemble = listOf(assembleMember(10))
        val deeperTeams = mapOf(10L to 1)

        // 답장 전: 아무 원본도 답장되지 않음
        val before =
            service(receivedPapers = papers, assembleParticipants = participants, assembleMembers = membersForAssemble, deeperTeams = deeperTeams)
                .getMyReceivedV2(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(before.rollingPapers).allMatch { !it.hasReplied }
        assertThat(before.rollingPapers).allMatch { !it.fromGift }

        // 601 에 답장한 뒤: 601 만 true
        val after =
            service(
                receivedPapers = papers,
                repliedOriginIds = setOf(601),
                assembleParticipants = participants,
                assembleMembers = membersForAssemble,
                deeperTeams = deeperTeams,
            ).getMyReceivedV2(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(after.rollingPapers.single { it.rollingPaperId == 601L }.hasReplied).isTrue()
        assertThat(after.rollingPapers.single { it.rollingPaperId == 602L }.hasReplied).isFalse()
        assertThat(after.rollingPapers).allMatch { !it.fromGift }
    }

    @Test
    fun `보낸 목록 v2 참여자가 없으면 pendingRollingPapers 는 빈 배열이다`() {
        val response = service(myParticipantExists = false).getMySentV2(RollingPaperPrincipal.Member(MemberId(1)))
        assertThat(response.rollingPapers).isEmpty()
        assertThat(response.pendingRollingPapers).isEmpty()
    }

    @Test
    fun `보낸 목록 v2 pendingRollingPapers 는 SENT gift 만 작성 시각 내림차순으로 담고 DRAFT·다른 기수는 뺀다`() {
        val old = sentGift(giftId = 1, name = "민수", createdAt = Instant.parse("2026-12-20T00:00:00Z"))
        val recent = sentGift(giftId = 2, name = "영희", createdAt = Instant.parse("2026-12-21T00:00:00Z"))
        val draft = draftGift(giftId = 3, name = "철수")
        val otherCohort = sentGift(giftId = 4, name = "다른기수", createdAt = Instant.parse("2026-12-22T00:00:00Z"), cohortId = 18)

        val response =
            service(sentGifts = listOf(old, recent, draft, otherCohort))
                .getMySentV2(RollingPaperPrincipal.Member(MemberId(1)))

        assertThat(response.pendingRollingPapers.map { it.giftId }).containsExactly(2, 1) // 작성 시각 내림차순, DRAFT·다른 기수 제외
        assertThat(response.pendingRollingPapers.first().recipientName).isEqualTo("영희")
    }

    @Test
    fun `보낸 목록 v2 pendingRollingPapers 항목에 해당 gift 의 token 이 담긴다`() {
        val gift = sentGift(giftId = 7, name = "영희", createdAt = Instant.parse("2026-12-21T00:00:00Z"))

        val response =
            service(sentGifts = listOf(gift))
                .getMySentV2(RollingPaperPrincipal.Member(MemberId(1)))

        val item = response.pendingRollingPapers.single()
        assertThat(item.giftId).isEqualTo(7)
        assertThat(item.token).isEqualTo(gift.token) // '링크 다시 공유하기'에서 쓸 링크 값
    }

    // --- 04 친구 페이지 ---

    @Test
    fun `04 대상이 현재 기수 디퍼가 아니면 404 다`() {
        assertThatThrownBy { service(isDeeper = false).getMemberRollingPapers(MemberId(2), MemberId(1)) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(RollingPaperExceptionCode.PAGE_OWNER_NOT_FOUND.code)
            }
    }

    @Test
    fun `04 받은 글 없는 디퍼는 빈 목록이고 owner 는 디퍼로 나온다`() {
        // myParticipantExists=false → 주인·보는 사람 참여자 행 없음(받은 적 없음)
        val response =
            service(
                isDeeper = true,
                myParticipantExists = false,
                assembleMembers = listOf(assembleMember(2)),
                deeperTeams = mapOf(2L to 1),
            ).getMemberRollingPapers(MemberId(2), MemberId(1))

        assertThat(response.rollingPapers).isEmpty()
        assertThat(response.receivedCount).isZero()
        assertThat(response.owner.isDeeper).isTrue()
    }

    @Test
    fun `04 비밀 카드는 sender·content·createdAt 가 null 이고 내가 쓴 PRIVATE 는 보이며 writtenByMe true 다`() {
        // 주인=회원2. 601=내가(1) 쓴 PRIVATE, 602=제3자(3) PRIVATE, 603=제3자 PUBLIC
        val papers =
            listOf(
                pagePaper(601, sender = 1, receiver = 2, visibility = RollingPaperVisibility.PRIVATE),
                pagePaper(602, sender = 3, receiver = 2, visibility = RollingPaperVisibility.PRIVATE),
                pagePaper(603, sender = 3, receiver = 2, visibility = RollingPaperVisibility.PUBLIC),
            )
        val response =
            service(
                isDeeper = true,
                receivedPapers = papers,
                assembleParticipants = listOf(assembleParticipant(1, 10), assembleParticipant(3, 30)),
                assembleMembers = listOf(assembleMember(2), assembleMember(10), assembleMember(30)),
                deeperTeams = mapOf(2L to 1, 10L to 1, 30L to 1),
            ).getMemberRollingPapers(MemberId(2), MemberId(1))

        val mine = response.rollingPapers.single { it.rollingPaperId == 601L }
        assertThat(mine.writtenByMe).isTrue()
        assertThat(mine.isSecret).isFalse()
        assertThat(mine.sender).isNotNull
        assertThat(mine.content).isNotNull

        val secret = response.rollingPapers.single { it.rollingPaperId == 602L }
        assertThat(secret.isSecret).isTrue()
        assertThat(secret.sender).isNull()
        assertThat(secret.content).isNull()
        assertThat(secret.createdAt).isNull()
        assertThat(secret.writtenByMe).isFalse()
        assertThat(secret.stationery).isEqualTo(RollingPaperStationery.HOLLY) // 편지지는 유지
        assertThat(secret.visibility).isEqualTo(RollingPaperVisibility.PRIVATE)

        val publicCard = response.rollingPapers.single { it.rollingPaperId == 603L }
        assertThat(publicCard.isSecret).isFalse()
        assertThat(publicCard.writtenByMe).isFalse()
        assertThat(publicCard.sender).isNotNull
    }

    // --- D1 초대장 / D3 ---

    @Test
    fun `D1 초대장은 이름·받은 수를 주고 내 초대장이면 isMine true 다(디퍼 주인)`() {
        // 참여자 id == 회원 id 로 맞춘다(FakeMemberPort.findByMemberId 가 id=회원id 인 참여자를 주므로).
        val owner = assembleParticipant(50, 50)

        fun preview(viewer: RollingPaperPrincipal?) =
            service(
                inviteOwner = owner,
                assembleParticipants = listOf(owner),
                assembleMembers = listOf(assembleMember(50)),
                deeperTeams = mapOf(50L to 1),
                receivedCount = 3,
            ).getInvitePreview("slug", viewer)

        val mine = preview(RollingPaperPrincipal.Member(MemberId(50)))
        assertThat(mine.ownerName).isEqualTo("회원50")
        assertThat(mine.receivedCount).isEqualTo(3)
        assertThat(mine.isMine).isTrue()
        assertThat(preview(RollingPaperPrincipal.Member(MemberId(99))).isMine).isFalse() // 다른 사람
        assertThat(preview(RollingPaperPrincipal.External(ExternalMemberId(50))).isMine).isFalse() // 숫자만 같은 외부인(#802)
        assertThat(preview(null).isMine).isFalse() // 비로그인
    }

    @Test
    fun `PENDING(비디퍼) 주인이 자기 D1 을 열면 isMine true 다`() {
        // 표시용 memberId 는 비디퍼라 null 이지만, 참여자 id 비교라 isMine 이 맞게 true 가 된다.
        val owner = assembleParticipant(50, 50)
        val preview =
            service(
                inviteOwner = owner,
                assembleParticipants = listOf(owner),
                assembleMembers = listOf(assembleMember(50, MemberStatus.PENDING)),
                deeperTeams = emptyMap(),
            ).getInvitePreview("slug", RollingPaperPrincipal.Member(MemberId(50)))

        assertThat(preview.isMine).isTrue()
        assertThat(preview.ownerName).isEqualTo("회원50")
    }

    @Test
    fun `외부인 주인이 자기 D1 을 열면 isMine true 다`() {
        // 외부인 참여자(60)는 memberId 가 없고 externalMemberId(7)로만 찾힌다(#802).
        val owner = RollingPaperMember(id = RollingPaperMemberId(60), externalMemberId = ExternalMemberId(7), inviteSlug = "a".repeat(16))

        fun preview(viewer: RollingPaperPrincipal) =
            service(
                inviteOwner = owner,
                assembleParticipants = listOf(owner),
                externalMembers = listOf(ExternalMember(id = ExternalMemberId(7), provider = OAuthProvider.KAKAO, externalId = "k7", name = "외부인7")),
            ).getInvitePreview("slug", viewer)

        assertThat(preview(RollingPaperPrincipal.External(ExternalMemberId(7))).isMine).isTrue()
        assertThat(preview(RollingPaperPrincipal.External(ExternalMemberId(8))).isMine).isFalse()
    }

    @Test
    fun `없는 slug 는 D1·D3 모두 404 다`() {
        assertThatThrownBy { service(inviteOwner = null).getInvitePreview("x", null) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(RollingPaperExceptionCode.INVITE_NOT_FOUND.code)
            }
        assertThatThrownBy { service(inviteOwner = null).getRollingPapersByInvite("x", RollingPaperPrincipal.Member(MemberId(1))) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(RollingPaperExceptionCode.INVITE_NOT_FOUND.code)
            }
    }

    @Test
    fun `탈퇴·삭제한 주인의 초대링크는 404 다`() {
        val owner = assembleParticipant(100, 50)
        assertThatThrownBy {
            service(
                inviteOwner = owner,
                assembleParticipants = listOf(owner),
                assembleMembers = listOf(assembleMember(50, MemberStatus.WITHDRAWN)),
            ).getInvitePreview("slug", null)
        }.isInstanceOfSatisfying(BusinessException::class.java) {
            assertThat(it.getCode().getCode()).isEqualTo(RollingPaperExceptionCode.INVITE_NOT_FOUND.code)
        }
    }

    // --- 받는 사람 목록 ---

    @Test
    fun `본인은 빼고 팀 번호 오름차순 - 같은 팀 내 이름 가나다순 - 미배정은 맨 뒤로 준다`() {
        val me = 1L
        val recipients =
            listOf(
                recipient(2, "하늘", teamNumber = 1),
                recipient(3, "가람", teamNumber = 2),
                recipient(4, "바다", teamNumber = 1),
                recipient(5, "나래", teamNumber = null),
                recipient(6, "자두", teamNumber = 2),
                recipient(me, "미르", teamNumber = 1),
            )

        val response = service(recipients = recipients).getRecipients(MemberId(me))

        assertThat(response.recipients.map { it.name }).containsExactly("바다", "하늘", "가람", "자두", "나래")
        assertThat(response.recipients.map { it.memberId }).containsExactly(4L, 2L, 3L, 6L, 5L)
    }

    @Test
    fun `alreadyWritten 은 내가 쓴 수신자면 true, 아니면 false 다`() {
        val recipients = listOf(recipient(2, "가람"), recipient(3, "나래"))

        val response = service(recipients = recipients, writtenReceiverIds = setOf(3L)).getRecipients(MemberId(1))

        assertThat(response.recipients.single { it.memberId == 2L }.alreadyWritten).isFalse()
        assertThat(response.recipients.single { it.memberId == 3L }.alreadyWritten).isTrue()
    }

    @Test
    fun `내 참여자 행이 없으면 아무도 alreadyWritten 이 아니다(조회가 참여자를 만들지 않는다)`() {
        val recipients = listOf(recipient(2, "가람"), recipient(3, "나래"))

        val response =
            service(recipients = recipients, writtenReceiverIds = setOf(3L), myParticipantExists = false)
                .getRecipients(MemberId(1))

        assertThat(response.recipients).allMatch { !it.alreadyWritten }
    }

    @Test
    fun `팀 번호와 파트가 없으면 null 로 내려준다`() {
        val recipients = listOf(recipient(2, "가람", teamNumber = null, part = null))

        val response = service(recipients = recipients).getRecipients(MemberId(1))

        val only = response.recipients.single()
        assertThat(only.teamNumber).isNull()
        assertThat(only.part).isNull()
    }

    @Test
    fun `myTeamNumber 는 로그인 회원의 현재 기수 팀이고 없으면 null 이다`() {
        assertThat(service(myTeamNumber = 3).getRecipients(MemberId(1)).myTeamNumber).isEqualTo(3)
        assertThat(service(myTeamNumber = null).getRecipients(MemberId(1)).myTeamNumber).isNull()
    }

    // ----------------------------------------------------------------------------
    // fixtures · fakes
    // ----------------------------------------------------------------------------

    private fun recipient(
        id: Long,
        name: String,
        teamNumber: Int? = 1,
        part: MemberPart? = MemberPart.SERVER,
    ): RollingPaperRecipient = RollingPaperRecipient(memberId = id, name = name, teamNumber = teamNumber, part = part)

    private fun assembleMember(
        id: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
    ): Member = Member(id = MemberId(id), name = "회원$id", signupEmail = "m$id@x.io", part = MemberPart.SERVER, status = status)

    private fun assembleParticipant(
        participantId: Long,
        memberId: Long,
    ): RollingPaperMember = RollingPaperMember(id = RollingPaperMemberId(participantId), memberId = MemberId(memberId), inviteSlug = "a".repeat(16))

    /** 임의 주인(receiver)·공개범위 글. 04 페이지 검증용. */
    private fun pagePaper(
        id: Long,
        sender: Long,
        receiver: Long,
        visibility: RollingPaperVisibility,
    ): RollingPaper =
        RollingPaper(
            id = RollingPaperId(id),
            senderId = RollingPaperMemberId(sender),
            receiverId = RollingPaperMemberId(receiver),
            cohortId = CohortId(cohort),
            stationery = RollingPaperStationery.HOLLY,
            visibility = visibility,
            content = "내용$id",
            requestKey = "r$id",
            createdAt = Instant.parse("2026-12-22T00:00:00Z"),
        )

    /** 내가(참여자 1) 받은 글. 보낸 참여자 id 만 지정. */
    private fun receivedPaper(
        id: Long,
        senderParticipant: Long,
        replyTo: Long? = null,
    ): RollingPaper =
        RollingPaper(
            id = RollingPaperId(id),
            senderId = RollingPaperMemberId(senderParticipant),
            receiverId = RollingPaperMemberId(1),
            cohortId = CohortId(cohort),
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "내용",
            replyToId = replyTo?.let { RollingPaperId(it) },
            requestKey = "r$id",
            createdAt = Instant.parse("2026-12-22T00:00:00Z"),
        )

    /** 내(참여자 1)가 보낸 SENT gift. 보낸 탭(대기 중) 검증용. */
    private fun sentGift(
        giftId: Long,
        name: String,
        createdAt: Instant,
        cohortId: Long = cohort,
    ): RollingPaperGift =
        RollingPaperGift(
            id = RollingPaperGiftId(giftId),
            cohortId = CohortId(cohortId),
            senderId = RollingPaperMemberId(1),
            recipientName = name,
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "내용$giftId",
            // giftId 별로 구분되는 16자 token
            token = "tok" + "$giftId".padStart(13, '0'),
            requestKey = "r$giftId",
            status = RollingPaperGiftStatus.SENT,
            sentAt = createdAt,
            createdAt = createdAt,
        )

    private fun draftGift(
        giftId: Long,
        name: String,
    ): RollingPaperGift =
        RollingPaperGift(
            id = RollingPaperGiftId(giftId),
            cohortId = CohortId(cohort),
            senderId = RollingPaperMemberId(1),
            recipientName = name,
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "내용$giftId",
            token = "d".repeat(16),
            requestKey = "r$giftId",
            status = RollingPaperGiftStatus.DRAFT,
            createdAt = Instant.parse("2026-12-19T00:00:00Z"),
        )

    private class FakeRecipientPort(
        private val recipients: List<RollingPaperRecipient>,
        private val myTeamNumber: Int?,
        private val cohort: Long,
        private val deeper: Boolean,
        private val deeperTeams: Map<Long, Int?>,
    ) : RollingPaperRecipientPersistencePort {
        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> {
            require(cohortId.value == cohort) { "현재 기수 기준으로 조회해야 한다" }
            return recipients
        }

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean = deeper

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ): Int? = myTeamNumber

        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = deeperTeams.filterKeys { it in memberIds }
    }

    private class FakeWrittenReceiverPort(
        private val writtenReceiverIds: Set<Long>,
        private val receivedCount: Int,
        private val sentCount: Int,
        private val newCount: Int,
        private val receivedPapers: List<RollingPaper>,
        private val repliedOriginIds: Set<Long> = emptySet(),
    ) : RollingPaperPersistencePort {
        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = writtenReceiverIds

        override fun findRepliedOriginIds(
            senderParticipantId: Long,
            originIds: Set<Long>,
        ): Set<Long> = repliedOriginIds intersect originIds

        override fun countReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = receivedCount

        override fun countSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): Int = sentCount

        override fun countNewReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = newCount

        override fun findReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = receivedPapers

        override fun findSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = receivedPapers

        override fun save(rollingPaper: RollingPaper): RollingPaper = throw NotImplementedError("조회 경로 미사용")

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = throw NotImplementedError("조회 경로 미사용")

        override fun findByIdOrNull(id: Long): RollingPaper? = throw NotImplementedError("조회 경로 미사용")
    }

    /** 보낸 탭(대기 중)용 gift 조회 fake. 주어진 gift 중 SENT·요청 참여자·요청 기수만 작성 시각 내림차순으로 돌려준다. */
    private class FakeGiftPort(
        private val gifts: List<RollingPaperGift>,
    ) : RollingPaperGiftPersistencePort {
        override fun findSentByParticipant(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaperGift> =
            gifts
                .filter {
                    it.status == RollingPaperGiftStatus.SENT &&
                        it.senderId.value == senderParticipantId &&
                        it.cohortId.value == cohortId &&
                        it.hiddenAt == null
                }.sortedWith(compareByDescending<RollingPaperGift> { it.createdAt }.thenByDescending { requireNotNull(it.id).value })

        override fun save(gift: RollingPaperGift): RollingPaperGift = throw NotImplementedError("조회 경로 미사용")

        override fun findByIdForUpdate(giftId: Long): RollingPaperGift? = throw NotImplementedError("조회 경로 미사용")

        override fun findBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): RollingPaperGift? = throw NotImplementedError("조회 경로 미사용")

        override fun findByToken(token: String): RollingPaperGift? = throw NotImplementedError("조회 경로 미사용")

        override fun findByTokenForUpdate(token: String): RollingPaperGift? = throw NotImplementedError("조회 경로 미사용")

        override fun findClaimedRollingPaperIdsIn(rollingPaperIds: Set<Long>): Set<Long> =
            gifts
                .filter { it.status == RollingPaperGiftStatus.CLAIMED }
                .mapNotNull { it.rollingPaperId?.value }
                .filter { it in rollingPaperIds }
                .toSet()
    }

    /** 내 참여자([exists])와 조립용 상대 참여자([participants])를 돌려주는 조회용 fake. */
    private class FakeMemberPort(
        private val exists: Boolean,
        private val participants: List<RollingPaperMember>,
        private val inviteOwner: RollingPaperMember?,
    ) : RollingPaperMemberPersistencePort {
        override fun lockActiveExternalMember(id: core.domain.externalMember.vo.ExternalMemberId): Boolean = true

        override fun findByMemberId(memberId: MemberId): RollingPaperMember? =
            if (exists) {
                RollingPaperMember(
                    id = RollingPaperMemberId(memberId.value),
                    memberId = memberId,
                    inviteSlug = "a1b2c3d4e5f6g7h8",
                )
            } else {
                null
            }

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember = throw NotImplementedError("조회 경로 미사용")

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = participants.filter { it.id in ids }

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = participants.firstOrNull { it.externalMemberId == externalMemberId }

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = inviteOwner
    }

    private class FakeExternalPort(
        private val externals: List<ExternalMember> = emptyList(),
    ) : ExternalMemberPersistencePort {
        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = externals.filter { it.id in ids }

        override fun save(externalMember: ExternalMember): ExternalMember = throw NotImplementedError("조회 경로 미사용")

        override fun findById(id: ExternalMemberId): ExternalMember? = externals.firstOrNull { it.id == id }

        override fun findLockedByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ): ExternalMember? = throw NotImplementedError("조회 경로 미사용")

        override fun findByIdForShare(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun hardDelete(id: ExternalMemberId): Unit = throw NotImplementedError("조회 경로 미사용")
    }

    private class FakeMemberQuery(
        private val memberName: String,
        private val membersForAssemble: List<Member>,
    ) : MemberQueryUseCase {
        override fun getMemberById(memberId: MemberId): Member =
            membersForAssemble.find { it.id == memberId }
                ?: Member(id = memberId, name = memberName, signupEmail = "m@x.io", status = MemberStatus.ACTIVE)

        override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = membersForAssemble.filter { it.id in memberIds }

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getAll() = throw NotImplementedError("미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("미사용")
    }

    private class FakeCohortQueryUseCase(
        private val active: Long,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = CohortId(active)

        override fun getActiveCohortValue(): String = active.toString()

        override fun findActiveCohortId(): CohortId = CohortId(active)
    }
}
