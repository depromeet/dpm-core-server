package core.persistence.community.meetup.mapper

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupParticipantId
import core.domain.community.meetup.vo.MeetupPlace
import core.domain.community.meetup.vo.OpenChatLink
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import core.entity.community.meetup.MeetupEntity
import core.entity.community.meetup.MeetupParticipantEntity

/** JPA 엔티티 ↔ 도메인 매핑. domain 모듈이 JPA 를 모르게 하기 위해 persistence 에서 수행. */
object MeetupEntityMapper {
    fun toDomain(entity: MeetupEntity): Meetup =
        Meetup(
            id = MeetupId(entity.id),
            hostMemberId = MemberId(entity.hostMemberId),
            category = MeetupCategory.valueOf(entity.category),
            title = entity.title,
            description = entity.description,
            meetAt = entity.meetAt,
            place =
                MeetupPlace(
                    name = entity.placeName,
                    address = entity.placeAddress,
                    naverMapUrl = entity.placeNaverMapUrl,
                ),
            placeDetail = entity.placeDetail,
            capacity = entity.capacity,
            representativeImageId = entity.representativeImageId?.let { ImageId(it) },
            openChatLink = entity.openChatLink?.takeIf { it.isNotBlank() }?.let { OpenChatLink(it) },
            openChatRegisteredAt = entity.openChatRegisteredAt,
            status = MeetupStatus.valueOf(entity.status),
            firstJoinNotifiedAt = entity.firstJoinNotifiedAt,
            reminderSentAt = entity.reminderSentAt,
            createdAt = entity.createdAt,
            updatedAt = entity.updatedAt,
            canceledAt = entity.canceledAt,
            deletedAt = entity.deletedAt,
            version = entity.version,
        )

    fun toEntity(domain: Meetup): MeetupEntity =
        MeetupEntity(
            id = domain.id?.value ?: 0L,
            hostMemberId = domain.hostMemberId.value,
            category = domain.category.name,
            title = domain.title,
            description = domain.description,
            meetAt = domain.meetAt,
            placeName = domain.place.name,
            placeAddress = domain.place.address,
            placeNaverMapUrl = domain.place.naverMapUrl,
            placeDetail = domain.placeDetail,
            capacity = domain.capacity,
            representativeImageId = domain.representativeImageId?.value,
            openChatLink = domain.openChatLink?.value,
            openChatRegisteredAt = domain.openChatRegisteredAt,
            status = domain.status.name,
            canceledAt = domain.canceledAt,
            firstJoinNotifiedAt = domain.firstJoinNotifiedAt,
            reminderSentAt = domain.reminderSentAt,
            version = domain.version,
            createdAt = domain.createdAt ?: domain.meetAt,
            updatedAt = domain.updatedAt ?: domain.meetAt,
            deletedAt = domain.deletedAt,
        )

    fun toDomain(entity: MeetupParticipantEntity): MeetupParticipant =
        MeetupParticipant(
            id = MeetupParticipantId(entity.id),
            meetupId = MeetupId(entity.meetupId),
            memberId = MemberId(entity.memberId),
            joinedAt = entity.joinedAt,
            canceledAt = entity.canceledAt,
        )

    fun toEntity(domain: MeetupParticipant): MeetupParticipantEntity =
        MeetupParticipantEntity(
            id = domain.id?.value ?: 0L,
            meetupId = domain.meetupId.value,
            memberId = domain.memberId.value,
            joinedAt = domain.joinedAt,
            canceledAt = domain.canceledAt,
        )
}
