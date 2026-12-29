package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingException
import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.exception.CoffeeChatAvailableTimeViolation
import core.domain.coffeeChat.setting.exception.CoffeeChatNotOpenableException
import core.domain.coffeeChat.setting.exception.InvalidCoffeeChatAvailableTimeException
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 본인 커피챗 설정 변경. 지금 활성 기수의 설정만 다룬다.
 * 활성 기수가 없으면 번호가 가장 큰 이전 기수로 넘어가지 않고 COHORT-404-1 로 끝낸다.
 * 그 기수의 활동 행이 남은 회원이 지난 기수에 설정을 새로 만들지 못하게 하려는 것이다.
 *
 * 열기와 마지막 가능한 시간 삭제가 동시에 들어와도 "가능한 시간 없이 열린 상태"가 남지 않아야 한다.
 * 그래서 설정을 바꾸는 모든 경로는 회원 행(members)을 먼저 잠그고, 그 뒤에 자격과 최신 설정을 읽어 판단한다.
 * - 설정 행은 처음 저장하기 전에는 없으므로 잠금 대상으로 쓰지 않는다. 없는 행을 잠그면 범위 잠금끼리 서로 기다릴 수 있다.
 * - 잠근 뒤의 조회가 앞선 트랜잭션의 커밋을 반드시 보도록 READ_COMMITTED 로 실행한다.
 * - 회원 영구 삭제, 승인·역할·활동 상태 변경도 같은 회원 행을 먼저 잠그므로 이 변경과 순서대로 처리된다.
 *   잠금을 기다리는 사이에 회원이 지워졌거나 자격을 잃었다면 저장하지 않고 MEMBER-404-04 로 끝낸다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatSettingCommandService(
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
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
            coffeeChatSettingPersistencePort.saveOpen(memberId, changed.cohortId, changed.isOpen)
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

    /**
     * 회원 행 잠금 → 활성 기수 조회 → 현재 기수 활동 회원 자격 확인 → 그 기수의 설정 조회 순서로 읽는다.
     * 자격은 디퍼 프로필 카드와 같은 기준이다. 잠그기 전에 확인한 자격은 잠금을 기다리는 동안 바뀔 수 있어 쓰지 않는다.
     * 활성 기수는 대체 없이 읽는다([CohortQueryUseCase.findActiveCohortId]). 없으면 [CohortNotFoundException].
     */
    private fun lockAndLoad(memberId: MemberId): CoffeeChatSetting {
        // 잠금 결과가 없으면 이미 영구 삭제된 회원이다. 설정 행을 넣으려 하면 외래키 위반이 되므로 여기서 끝낸다.
        val member = memberProfilePersistencePort.lockProfile(memberId.value) ?: throw notEligible()
        if (member.deletedAt != null || member.status == MemberStatus.WITHDRAWN) throw notEligible()
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, cohortId) ?: throw notEligible()
        return coffeeChatSettingPersistencePort.findByMemberIdAndCohortId(memberId, cohortId)
            ?: CoffeeChatSetting.initial(memberId, cohortId)
    }

    private fun notEligible(): BusinessException = BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)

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
