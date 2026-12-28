package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingException
import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberDeletedException
import core.application.member.application.exception.MemberNotFoundException
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.exception.CoffeeChatAvailableTimeViolation
import core.domain.coffeeChat.setting.exception.CoffeeChatNotOpenableException
import core.domain.coffeeChat.setting.exception.InvalidCoffeeChatAvailableTimeException
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 본인 커피챗 설정 변경.
 *
 * 열기와 마지막 가능한 시간 삭제가 동시에 들어와도 "가능한 시간 없이 열린 상태"가 남지 않아야 한다.
 * 그래서 설정을 바꾸는 모든 경로는 회원 행(members)을 먼저 잠그고, 그 뒤에 최신 설정을 읽어 판단한다.
 * - 설정 행은 처음 저장하기 전에는 없으므로 잠금 대상으로 쓰지 않는다. 없는 행을 잠그면 범위 잠금끼리 서로 기다릴 수 있다.
 * - 잠근 뒤의 조회가 앞선 트랜잭션의 커밋을 반드시 보도록 READ_COMMITTED 로 실행한다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatSettingCommandService(
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
) {
    /**
     * 열어두기 값만 바꾼다. 가능한 시간이 한 줄도 없는데 열려고 하면 COFFEE_CHAT_SETTING-409-01.
     * 닫아도 이미 진행 중인 신청과 확정된 일정에는 손대지 않는다.
     */
    fun changeOpen(
        memberId: MemberId,
        isOpen: Boolean,
    ): CoffeeChatSettingResponse {
        val current = lockAndLoad(memberId)
        val changed = translatingDomainErrors { current.changeOpen(isOpen) }
        if (changed.isOpen != current.isOpen) {
            coffeeChatSettingPersistencePort.saveOpen(memberId, changed.isOpen)
        }
        return CoffeeChatSettingResponse.from(changed)
    }

    /**
     * 가능한 시간 줄 전체를 요청 목록으로 덮어쓴다.
     * - [isOpen] 이 true 면 같은 트랜잭션에서 함께 연다(첫 시간 등록과 열기를 한 번에 저장).
     * - 빈 목록이면 전부 지우고 함께 닫는다. 이때 열기를 같이 요청하면 COFFEE_CHAT_SETTING-409-01.
     */
    fun replaceAvailableTimes(
        memberId: MemberId,
        items: List<CoffeeChatAvailableTimeRequest?>,
        isOpen: Boolean?,
    ): CoffeeChatAvailableTimesReplaceResponse {
        if (items.size > CoffeeChatSetting.MAX_AVAILABLE_TIMES) {
            throw CoffeeChatSettingException(CoffeeChatSettingExceptionCode.TOO_MANY_AVAILABLE_TIMES)
        }
        val times = translatingDomainErrors { items.map(::toAvailableTime) }
        val current = lockAndLoad(memberId)
        val replacement = translatingDomainErrors { current.replaceAvailableTimes(times, isOpen) }
        coffeeChatSettingPersistencePort.save(replacement.setting)
        return CoffeeChatAvailableTimesReplaceResponse.from(replacement)
    }

    private fun lockAndLoad(memberId: MemberId): CoffeeChatSetting {
        val member = memberProfilePersistencePort.lockProfile(memberId.value) ?: throw MemberNotFoundException()
        if (member.deletedAt != null || member.status == MemberStatus.WITHDRAWN) throw MemberDeletedException()
        return coffeeChatSettingPersistencePort.findByMemberId(memberId) ?: CoffeeChatSetting.initial(memberId)
    }

    private fun toAvailableTime(item: CoffeeChatAvailableTimeRequest?): CoffeeChatAvailableTime {
        val days = item?.daysOfWeek ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT)
        val startTime = item.startTime ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT)
        val endTime = item.endTime ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT)
        val daysOfWeek = days.map { it ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT) }
        if (daysOfWeek.distinct().size != daysOfWeek.size) {
            throw CoffeeChatSettingException(CoffeeChatSettingExceptionCode.DUPLICATED_DAY)
        }
        return CoffeeChatAvailableTime.of(
            daysOfWeek = daysOfWeek.toSet(),
            startMinute = parseTime(startTime),
            endMinute = parseTime(endTime),
            memo = item.memo,
        )
    }

    private fun parseTime(text: String): Int =
        CoffeeChatClockTime.parse(text)
            ?: throw CoffeeChatSettingException(CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT)

    private fun <T> translatingDomainErrors(block: () -> T): T =
        try {
            block()
        } catch (e: CoffeeChatNotOpenableException) {
            throw CoffeeChatSettingException(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME)
        } catch (e: InvalidCoffeeChatAvailableTimeException) {
            throw CoffeeChatSettingException(e.violation.toExceptionCode())
        }

    private fun CoffeeChatAvailableTimeViolation.toExceptionCode(): CoffeeChatSettingExceptionCode =
        when (this) {
            CoffeeChatAvailableTimeViolation.EMPTY_DAYS -> CoffeeChatSettingExceptionCode.EMPTY_DAYS
            CoffeeChatAvailableTimeViolation.MINUTE_OUT_OF_RANGE -> CoffeeChatSettingExceptionCode.INVALID_TIME_FORMAT
            CoffeeChatAvailableTimeViolation.NOT_HALF_HOUR_UNIT -> CoffeeChatSettingExceptionCode.NOT_HALF_HOUR_UNIT
            CoffeeChatAvailableTimeViolation.REVERSED -> CoffeeChatSettingExceptionCode.REVERSED_TIME
            CoffeeChatAvailableTimeViolation.MEMO_TOO_LONG -> CoffeeChatSettingExceptionCode.MEMO_TOO_LONG
            CoffeeChatAvailableTimeViolation.TOO_MANY -> CoffeeChatSettingExceptionCode.TOO_MANY_AVAILABLE_TIMES
            CoffeeChatAvailableTimeViolation.OVERLAPPED -> CoffeeChatSettingExceptionCode.OVERLAPPED_TIME
        }
}
