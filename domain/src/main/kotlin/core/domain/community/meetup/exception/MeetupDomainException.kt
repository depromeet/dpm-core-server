package core.domain.community.meetup.exception

/** 도메인 불변식 위반(제약 조건 위배). 서비스에서 포착 후 적절한 application 예외로 변환. */
open class MeetupDomainException(message: String) : RuntimeException(message)

class MeetupCapacityExceededDomainException(message: String) : MeetupDomainException(message)

class MeetupStateTransitionDomainException(message: String) : MeetupDomainException(message)
