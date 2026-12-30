package core.application.community.meetup.application.service

import core.application.community.meetup.application.exception.MeetupAlreadyTerminatedException
import core.application.community.meetup.application.exception.MeetupCapacityShrinkException
import core.application.community.meetup.application.exception.MeetupCategoryInvalidException
import core.application.community.meetup.application.exception.MeetupHostOnlyException
import core.application.community.meetup.application.exception.MeetupMeetAtInvalidException
import core.application.community.meetup.application.exception.MeetupNotEditableException
import core.application.community.meetup.application.exception.MeetupNotFoundException
import core.application.community.meetup.application.exception.MeetupOpenChatLinkInvalidException
import core.application.community.meetup.application.exception.MeetupPlaceInvalidException
import core.application.community.meetup.application.exception.MeetupRepresentativeImageInvalidException
import core.application.community.meetup.application.exception.MeetupTitleOrDescriptionInvalidException
import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.application.community.meetup.presentation.request.MeetupCreateRequest
import core.application.community.meetup.presentation.request.MeetupOpenChatUpdateRequest
import core.application.community.meetup.presentation.request.MeetupPlaceRequest
import core.application.community.meetup.presentation.request.MeetupUpdateRequest
import core.application.community.meetup.presentation.response.MeetupCreatedResponse
import core.application.community.meetup.presentation.response.MeetupOpenChatResponse
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.community.meetup.vo.OpenChatLink
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 모임 생성·수정·오픈채팅 등록·전체 취소 서비스.
 *
 * 공통 트랜잭션 규칙:
 * - 생성 시 meetup + 개설자 participant 1건 동시 insert (원자성).
 * - 수정·취소는 개설자만 호출 가능 (@Transactional 내에서 소유자 체크).
 * - 상태 CLOSED/CANCELED 모임은 수정 불가 → 409.
 *
 * 알림 발송([MeetupNotificationDispatcher])은 이벤트 발행 방식이며, 실제 Expo 푸시는
 * 트랜잭션 커밋 후 리스너에서 수행된다.
 */
@Service
@Transactional
class MeetupCommandService(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val meetupParticipantPersistencePort: MeetupParticipantPersistencePort,
    private val imagePersistencePort: ImagePersistencePort,
    private val notificationDispatcher: MeetupNotificationDispatcher,
    private val clock: Clock,
) {
    /** 모임 개설. 개설자 participant 자동 생성. */
    fun create(
        hostMemberId: MemberId,
        request: MeetupCreateRequest,
    ): MeetupCreatedResponse {
        val category = parseCategory(request.category)
        val meetAt = request.meetAt
        val now = now()
        if (meetAt.isBefore(now)) throw MeetupMeetAtInvalidException()

        val place = toMeetupPlace(request.place)
        val representativeImageId = request.representativeImageId?.let { ImageId(it) }
        if (representativeImageId != null) {
            verifyOwnedImage(hostMemberId, representativeImageId)
        }

        val meetup =
            try {
                Meetup.create(
                    hostMemberId = hostMemberId,
                    category = category,
                    title = request.title,
                    description = request.description,
                    meetAt = meetAt,
                    place = place,
                    placeDetail = request.placeDetail,
                    capacity = request.capacity,
                    representativeImageId = representativeImageId,
                    now = now,
                )
            } catch (e: IllegalArgumentException) {
                throw MeetupTitleOrDescriptionInvalidException(e.message)
            }

        val saved = meetupPersistencePort.save(meetup)
        val meetupId =
            saved.id
                ?: throw IllegalStateException("저장된 모임 id 가 null 일 수 없습니다")
        meetupParticipantPersistencePort.save(
            MeetupParticipant.create(
                meetupId = meetupId,
                memberId = hostMemberId,
                joinedAt = now,
            ),
        )
        return MeetupCreatedResponse(meetupId = meetupId.value, status = saved.status.name)
    }

    /** 모임 수정. 개설자 전용. 일정/장소 변경이면 참여자에게 알림 발송. */
    fun update(
        meetupId: MeetupId,
        hostMemberId: MemberId,
        request: MeetupUpdateRequest,
    ): Meetup {
        val meetup = loadForEdit(meetupId, hostMemberId)
        val currentCount = meetupParticipantPersistencePort.countActive(meetupId)

        val place = request.place?.let { toMeetupPlace(it) }
        val representativeImageId = request.representativeImageId?.let { ImageId(it) }
        if (representativeImageId != null) {
            verifyOwnedImage(hostMemberId, representativeImageId)
        }
        request.meetAt?.let { if (it.isBefore(now())) throw MeetupMeetAtInvalidException() }

        val result =
            try {
                meetup.update(
                    title = request.title,
                    description = request.description,
                    meetAt = request.meetAt,
                    place = place,
                    placeDetail = request.placeDetail,
                    capacity = request.capacity,
                    representativeImageId = representativeImageId,
                    currentParticipantCount = currentCount,
                )
            } catch (e: IllegalArgumentException) {
                // 인원 축소 vs 글자수 등 구분
                if (e.message?.contains("줄일 수 없습니다") == true) {
                    throw MeetupCapacityShrinkException()
                }
                throw MeetupTitleOrDescriptionInvalidException(e.message)
            }

        meetup.recomputeCapacityStatus(currentCount)
        val saved = meetupPersistencePort.save(meetup)

        if (result.requiresChangeNotification) {
            val recipients =
                meetupParticipantPersistencePort
                    .findActiveByMeetupId(meetupId)
                    .map { it.memberId }
                    .filter { it != hostMemberId }
            notificationDispatcher.notifyScheduleOrPlaceChanged(saved, recipients)
        }

        return saved
    }

    /** 전체 취소. 개설자 전용. 참여자 전원에게 알림 발송. */
    fun cancel(
        meetupId: MeetupId,
        hostMemberId: MemberId,
    ) {
        val meetup = loadMeetup(meetupId)
        if (!meetup.isHost(hostMemberId)) throw MeetupHostOnlyException()
        if (meetup.status.isTerminated()) throw MeetupAlreadyTerminatedException()

        val recipients =
            meetupParticipantPersistencePort
                .findActiveByMeetupId(meetupId)
                .map { it.memberId }
                .filter { it != hostMemberId }

        meetup.cancel(at = now())
        val saved = meetupPersistencePort.save(meetup)
        notificationDispatcher.notifyMeetupCanceled(saved, recipients)
    }

    /** 오픈채팅 등록·수정. 최초 등록이면 참여자에게 알림 발송. */
    fun updateOpenChat(
        meetupId: MeetupId,
        hostMemberId: MemberId,
        request: MeetupOpenChatUpdateRequest,
    ): MeetupOpenChatResponse {
        val meetup = loadForEdit(meetupId, hostMemberId)
        val link =
            try {
                OpenChatLink(request.link)
            } catch (e: IllegalArgumentException) {
                throw MeetupOpenChatLinkInvalidException()
            }
        val firstTime = meetup.setOpenChat(link = link, registeredAt = now())
        val saved = meetupPersistencePort.save(meetup)

        if (firstTime) {
            val recipients =
                meetupParticipantPersistencePort
                    .findActiveByMeetupId(meetupId)
                    .map { it.memberId }
                    .filter { it != hostMemberId }
            notificationDispatcher.notifyOpenChatRegistered(saved, recipients)
        }

        // 개설자가 수정했으므로 자기에게는 항상 보임 (isVisible=true).
        return MeetupOpenChatResponse(
            isVisible = true,
            isRegistered = true,
            link = saved.openChatLink?.value,
        )
    }

    /** 수정·오픈채팅 공통 선조회(개설자 체크, 수정 가능 상태 체크). */
    private fun loadForEdit(
        meetupId: MeetupId,
        hostMemberId: MemberId,
    ): Meetup {
        val meetup = loadMeetup(meetupId)
        if (!meetup.isHost(hostMemberId)) throw MeetupHostOnlyException()
        if (meetup.status.isTerminated()) throw MeetupNotEditableException()
        return meetup
    }

    private fun loadMeetup(meetupId: MeetupId): Meetup =
        meetupPersistencePort.findById(meetupId) ?: throw MeetupNotFoundException()

    private fun parseCategory(raw: String): MeetupCategory =
        MeetupCategory.fromOrNull(raw) ?: throw MeetupCategoryInvalidException()

    private fun toMeetupPlace(request: MeetupPlaceRequest): MeetupPlace =
        try {
            MeetupPlace(name = request.name, address = request.address, naverMapUrl = request.naverMapUrl)
        } catch (e: IllegalArgumentException) {
            throw MeetupPlaceInvalidException()
        }

    /** 공통 이미지 API 로 선업로드된 **본인 소유** 이미지인지 검증. */
    private fun verifyOwnedImage(
        memberId: MemberId,
        imageId: ImageId,
    ) {
        val image = imagePersistencePort.findById(imageId) ?: throw MeetupRepresentativeImageInvalidException()
        if (!image.isOwnedBy(memberId)) throw MeetupRepresentativeImageInvalidException()
    }

    // meetAt 은 Asia/Seoul 기준 LocalDateTime 이고 공용 Clock 은 UTC 이므로
    // 과거 일시 검증을 위해 wall-clock 을 Asia/Seoul 기준으로 변환한다.
    private fun now(): LocalDateTime = LocalDateTime.ofInstant(clock.instant(), KST)

    companion object {
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
