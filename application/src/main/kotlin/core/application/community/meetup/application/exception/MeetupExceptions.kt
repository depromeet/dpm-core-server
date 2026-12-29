package core.application.community.meetup.application.exception

import core.application.common.exception.BusinessException

class MeetupNotFoundException : BusinessException(MeetupExceptionCode.MEETUP_NOT_FOUND)

class MeetupParticipantNotFoundException : BusinessException(MeetupExceptionCode.PARTICIPANT_NOT_FOUND)

class MeetupAlreadyJoinedException : BusinessException(MeetupExceptionCode.ALREADY_JOINED)

class MeetupCapacityFullException : BusinessException(MeetupExceptionCode.CAPACITY_FULL)

class MeetupNotJoinableException : BusinessException(MeetupExceptionCode.NOT_JOINABLE_STATUS)

class MeetupHostOnlyException : BusinessException(MeetupExceptionCode.HOST_ONLY)

class MeetupHostCannotSelfCancelException : BusinessException(MeetupExceptionCode.HOST_CANNOT_SELF_CANCEL)

class MeetupNotEditableException : BusinessException(MeetupExceptionCode.MEETUP_NOT_EDITABLE)

class MeetupAlreadyTerminatedException : BusinessException(MeetupExceptionCode.MEETUP_ALREADY_TERMINATED)

class MeetupTitleOrDescriptionInvalidException(message: String? = null) :
    BusinessException(MeetupExceptionCode.TITLE_OR_DESCRIPTION_INVALID) {
    val detail: String? = message
}

class MeetupMeetAtInvalidException : BusinessException(MeetupExceptionCode.MEET_AT_INVALID)

class MeetupPlaceInvalidException : BusinessException(MeetupExceptionCode.PLACE_INVALID)

class MeetupCapacityShrinkException : BusinessException(MeetupExceptionCode.CAPACITY_SHRINK_INVALID)

class MeetupOpenChatLinkInvalidException : BusinessException(MeetupExceptionCode.OPEN_CHAT_LINK_INVALID)

class MeetupRepresentativeImageInvalidException : BusinessException(MeetupExceptionCode.REPRESENTATIVE_IMAGE_INVALID)

class MeetupCategoryInvalidException : BusinessException(MeetupExceptionCode.CATEGORY_INVALID)
