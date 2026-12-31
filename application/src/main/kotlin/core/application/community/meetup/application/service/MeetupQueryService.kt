package core.application.community.meetup.application.service

import core.application.community.meetup.application.exception.MeetupCategoryInvalidException
import core.application.community.meetup.application.exception.MeetupNotFoundException
import core.application.community.meetup.presentation.response.MeetupDetailResponse
import core.application.community.meetup.presentation.response.MeetupOpenChatResponse
import core.application.community.meetup.presentation.response.MeetupParticipantRef
import core.application.community.meetup.presentation.response.MeetupPlaceResponse
import core.application.community.meetup.presentation.response.MeetupShareResponse
import core.application.community.meetup.presentation.response.MeetupSummaryResponse
import core.application.community.meetup.presentation.response.MeetupsResponse
import core.application.community.meetup.presentation.response.MyMeetupSummaryResponse
import core.application.community.meetup.presentation.response.MyMeetupsResponse
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.enums.MeetupViewerRole
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 모임 조회 서비스.
 *
 * 응답 조립 원칙:
 * - participants 는 memberId 와 joinedAt 만. 프로필(이름·파트·기수)은 멤버 조회 API 에서 별도 fetch.
 * - openChat.isVisible = (isHost || isJoined) && status != CANCELED.
 * - 목록은 CLOSED·CANCELED 제외, 상세는 포함 (단 삭제는 전 API 에서 404).
 */
@Service
@Transactional(readOnly = true)
class MeetupQueryService(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val participantPersistencePort: MeetupParticipantPersistencePort,
    private val imageUrlResolver: MeetupImageUrlResolver,
    private val shareUrlResolver: MeetupShareUrlResolver,
) {
    /** 메인 목록 (GET /meetups). */
    fun listActive(
        category: String?,
        viewerMemberId: MemberId,
    ): MeetupsResponse {
        val categoryEnum = category?.let { MeetupCategory.fromOrNull(it) ?: throw MeetupCategoryInvalidException() }
        val meetups =
            meetupPersistencePort.findActive(
                category = categoryEnum,
                activeStatuses = ACTIVE_LIST_STATUSES,
            )
        if (meetups.isEmpty()) return MeetupsResponse(emptyList())

        val ids = meetups.mapNotNull { it.id }
        val countByMeetup = participantPersistencePort.countActiveByMeetupIds(ids)
        val joinedIds = participantPersistencePort.findJoinedMeetupIds(viewerMemberId, ids)

        val summaries =
            meetups.map { meetup ->
                val meetupId = meetup.id ?: return@map null
                MeetupSummaryResponse(
                    meetupId = meetupId.value,
                    category = meetup.category.name,
                    title = meetup.title,
                    description = meetup.description,
                    meetAt = meetup.meetAt,
                    placeName = meetup.place.name,
                    participantCount = countByMeetup[meetupId] ?: 0,
                    capacity = meetup.capacity,
                    status = meetup.status.name,
                    representativeImageUrl = imageUrlResolver.resolveUrl(meetup.representativeImageId, viewerMemberId),
                    hostMemberId = meetup.hostMemberId.value,
                    isJoined = meetupId in joinedIds,
                    isHost = meetup.hostMemberId == viewerMemberId,
                )
            }.filterNotNull()

        return MeetupsResponse(summaries)
    }

    /** 상세 (GET /meetups/{id}). */
    fun getDetail(
        meetupId: MeetupId,
        viewerMemberId: MemberId,
    ): MeetupDetailResponse {
        val meetup = meetupPersistencePort.findById(meetupId) ?: throw MeetupNotFoundException()
        val participants = participantPersistencePort.findActiveByMeetupId(meetupId)
        val count = participants.size

        val isHost = meetup.isHost(viewerMemberId)
        val isJoined = participants.any { it.memberId == viewerMemberId }
        val viewerRole =
            when {
                isHost -> MeetupViewerRole.HOST
                isJoined -> MeetupViewerRole.PARTICIPANT
                else -> MeetupViewerRole.GUEST
            }

        val openChat = buildOpenChat(meetup, isHost = isHost, isJoined = isJoined)

        return MeetupDetailResponse(
            meetupId = meetupId.value,
            category = meetup.category.name,
            title = meetup.title,
            description = meetup.description,
            meetAt = meetup.meetAt,
            place =
                MeetupPlaceResponse(
                    name = meetup.place.name,
                    address = meetup.place.address,
                    naverMapUrl = meetup.place.naverMapUrl,
                ),
            placeDetail = meetup.placeDetail,
            capacity = meetup.capacity,
            participantCount = count,
            representativeImageUrl = imageUrlResolver.resolveUrl(meetup.representativeImageId, viewerMemberId),
            status = meetup.status.name,
            hostMemberId = meetup.hostMemberId.value,
            participants =
                participants.map {
                    MeetupParticipantRef(
                        memberId = it.memberId.value,
                        joinedAt = it.joinedAt,
                    )
                },
            viewerRole = viewerRole.name,
            isJoined = isJoined,
            openChat = openChat,
            canceledAt = meetup.canceledAt,
        )
    }

    /** 내 모임 (GET /meetups/my). */
    fun listMy(
        memberId: MemberId,
        period: MyMeetupPeriod,
        role: MyMeetupRole,
    ): MyMeetupsResponse {
        val counts =
            meetupPersistencePort.countMyMeetups(
                memberId = memberId,
                upcomingStatuses = UPCOMING_STATUSES,
                pastStatuses = PAST_STATUSES,
            )
        val statuses =
            when (period) {
                MyMeetupPeriod.UPCOMING -> UPCOMING_STATUSES
                MyMeetupPeriod.PAST -> PAST_STATUSES
            }
        val includeHosted = role == MyMeetupRole.ALL || role == MyMeetupRole.HOSTED
        val includeJoined = role == MyMeetupRole.ALL || role == MyMeetupRole.JOINED
        val meetups =
            meetupPersistencePort.findMyMeetups(
                memberId = memberId,
                includeHosted = includeHosted,
                includeJoined = includeJoined,
                statuses = statuses,
            )

        val ids = meetups.mapNotNull { it.id }
        val countByMeetup = participantPersistencePort.countActiveByMeetupIds(ids)

        val summaries =
            meetups.map { meetup ->
                val mid = meetup.id ?: return@map null
                val myRole =
                    if (meetup.hostMemberId == memberId) {
                        MeetupViewerRole.HOST
                    } else {
                        MeetupViewerRole.PARTICIPANT
                    }
                MyMeetupSummaryResponse(
                    meetupId = mid.value,
                    category = meetup.category.name,
                    title = meetup.title,
                    meetAt = meetup.meetAt,
                    placeName = meetup.place.name,
                    participantCount = countByMeetup[mid] ?: 0,
                    capacity = meetup.capacity,
                    status = meetup.status.name,
                    representativeImageUrl = imageUrlResolver.resolveUrl(meetup.representativeImageId, memberId),
                    myRole = myRole.name,
                    isCanceled = meetup.isCanceled(),
                )
            }.filterNotNull()

        return MyMeetupsResponse(
            upcomingCount = counts.upcomingCount,
            pastCount = counts.pastCount,
            meetups = summaries,
        )
    }

    /** 공유 (GET /meetups/{id}/share). */
    fun getShare(meetupId: MeetupId): MeetupShareResponse {
        val meetup = meetupPersistencePort.findById(meetupId) ?: throw MeetupNotFoundException()
        val count = participantPersistencePort.countActive(meetupId)
        return MeetupShareResponse(
            meetupId = meetupId.value,
            title = meetup.title,
            category = meetup.category.name,
            meetAt = meetup.meetAt,
            placeName = meetup.place.name,
            participantCount = count,
            capacity = meetup.capacity,
            shareUrl = shareUrlResolver.shareUrl(meetupId),
        )
    }

    private fun buildOpenChat(
        meetup: Meetup,
        isHost: Boolean,
        isJoined: Boolean,
    ): MeetupOpenChatResponse {
        val isVisible = (isHost || isJoined) && !meetup.isCanceled()
        val isRegistered = meetup.openChatRegisteredAt != null && meetup.openChatLink != null
        return MeetupOpenChatResponse(
            isVisible = isVisible,
            isRegistered = isRegistered,
            link = if (isVisible && isRegistered) meetup.openChatLink?.value else null,
        )
    }

    companion object {
        val ACTIVE_LIST_STATUSES: Set<MeetupStatus> = setOf(MeetupStatus.OPEN, MeetupStatus.FULL)
        val UPCOMING_STATUSES: Set<MeetupStatus> = setOf(MeetupStatus.OPEN, MeetupStatus.FULL)
        val PAST_STATUSES: Set<MeetupStatus> = setOf(MeetupStatus.CLOSED, MeetupStatus.CANCELED)
    }
}

enum class MyMeetupPeriod { UPCOMING, PAST }

enum class MyMeetupRole { ALL, HOSTED, JOINED }
