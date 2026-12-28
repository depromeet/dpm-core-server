package core.application.support

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import java.time.DayOfWeek
import java.time.Instant

/** Fake 포트와 실제 커피챗 설정 서비스를 조립한다. [events] 는 회원 행 잠금과 저장소 호출 순서를 기록한다. */
class CoffeeChatSettingTestFixture {
    val events = mutableListOf<String>()
    val settings = FakeCoffeeChatSettingPersistencePort(events)
    val members = FakeMemberProfileLockPort(events)
    val commandService = CoffeeChatSettingCommandService(settings, members)
    val queryService = CoffeeChatSettingQueryService(settings)

    fun addMember(
        memberId: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: Instant? = null,
    ): MemberId {
        members.profiles[memberId] =
            MemberProfile(
                memberId = memberId,
                name = "회원$memberId",
                part = MemberPart.SERVER,
                status = status,
                deletedAt = deletedAt,
                completedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        return MemberId(memberId)
    }

    /** 컨텍스트를 공유하는 테스트가 메서드마다 처음 상태로 되돌릴 때 쓴다. */
    fun reset() {
        settings.clear()
        members.profiles.clear()
        events.clear()
    }

    companion object {
        fun line(
            days: List<DayOfWeek?>?,
            start: String?,
            end: String?,
            memo: String? = null,
        ) = CoffeeChatAvailableTimeRequest(daysOfWeek = days, startTime = start, endTime = end, memo = memo)
    }
}

/** 회원 행 잠금만 흉내 낸다. 커피챗 설정은 잠금 조회 외의 프로필 기능을 쓰지 않는다. */
class FakeMemberProfileLockPort(
    private val events: MutableList<String>,
) : MemberProfilePersistencePort {
    val profiles = mutableMapOf<Long, MemberProfile>()

    @Synchronized
    override fun lockProfile(memberId: Long): MemberProfile? {
        events += "lock:$memberId"
        return profiles[memberId]
    }

    override fun findProfile(memberId: Long): MemberProfile? = throw UnsupportedOperationException()

    override fun completeProfile(
        memberId: Long,
        name: String,
        part: MemberPart,
    ): Boolean = throw UnsupportedOperationException()

    override fun resetCompletion(memberId: Long): Unit = throw UnsupportedOperationException()

    override fun hasAppleAccount(memberId: Long): Boolean = throw UnsupportedOperationException()
}
