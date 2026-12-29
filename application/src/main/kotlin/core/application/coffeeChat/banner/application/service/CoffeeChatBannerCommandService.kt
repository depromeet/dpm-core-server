package core.application.coffeeChat.banner.application.service

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerExceptionCode
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.exception.InvalidCoffeeChatBannerException
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 운영진의 배너 등록·수정. 배너의 기수는 요청으로 받지 않고 항상 현재 활성 기수로 정한다.
 * 운영진 권한은 현재 활성 기수 역할에만 유효하므로, 다른 기수 배너는 없는 배너와 같이 404 로 응답한다.
 *
 * 요청 권한을 계산한 뒤 활성 기수가 바뀌었을 수 있어, 여기서 읽은 활성 기수로 관리 권한을 다시 확인한다.
 */
@Service
@Transactional
class CoffeeChatBannerCommandService(
    private val coffeeChatBannerPersistencePort: CoffeeChatBannerPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val imagePersistencePort: ImagePersistencePort,
    private val managerVerifier: CoffeeChatBannerManagerVerifier,
    private val clock: Clock,
) {
    fun create(
        memberId: MemberId,
        command: CoffeeChatBannerSaveCommand,
    ): CoffeeChatBannerManagementResponse {
        val cohortId = manageableCohortId(memberId)
        validate(command)
        requireOwnImage(memberId, command.imageId)
        val banner =
            CoffeeChatBanner.create(
                cohortId = cohortId,
                imageId = command.imageId,
                text = command.text,
                linkUrl = command.linkUrl,
                startAt = command.startAt,
                endAt = command.endAt,
                displayOrder = command.displayOrder,
                now = clock.instant(),
            )
        return CoffeeChatBannerManagementResponse.from(coffeeChatBannerPersistencePort.save(banner))
    }

    fun update(
        memberId: MemberId,
        bannerId: CoffeeChatBannerId,
        command: CoffeeChatBannerSaveCommand,
    ): CoffeeChatBannerManagementResponse {
        val cohortId = manageableCohortId(memberId)
        validate(command)
        val banner =
            coffeeChatBannerPersistencePort.findById(bannerId)?.takeIf { it.belongsTo(cohortId) }
                ?: throw CoffeeChatBannerNotFoundException()
        // 이미지를 바꿀 때만 소유자를 확인한다. 다른 운영진이 올린 기존 이미지는 그대로 둘 수 있다.
        if (banner.imageId != command.imageId) requireOwnImage(memberId, command.imageId)
        banner.update(
            imageId = command.imageId,
            text = command.text,
            linkUrl = command.linkUrl,
            startAt = command.startAt,
            endAt = command.endAt,
            displayOrder = command.displayOrder,
            now = clock.instant(),
        )
        return CoffeeChatBannerManagementResponse.from(coffeeChatBannerPersistencePort.save(banner))
    }

    private fun validate(command: CoffeeChatBannerSaveCommand) {
        if (command.imageId.value <= 0) throw invalid(CoffeeChatBannerExceptionCode.INVALID_IMAGE)
        if (!CoffeeChatBanner.isValidText(command.text)) throw invalid(CoffeeChatBannerExceptionCode.INVALID_TEXT)
        if (!CoffeeChatBanner.isValidLinkUrl(command.linkUrl)) {
            throw invalid(CoffeeChatBannerExceptionCode.INVALID_LINK_URL)
        }
        if (!CoffeeChatBanner.isValidPeriod(command.startAt, command.endAt)) {
            throw invalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD)
        }
    }

    /** 이미지 업로드 API 로 본인이 올린 이미지만 배너에 쓸 수 있다. 없는 이미지와 남의 이미지는 구분하지 않는다. */
    private fun requireOwnImage(
        memberId: MemberId,
        imageId: ImageId,
    ) {
        val image = imagePersistencePort.findById(imageId)
        if (image == null || !image.isOwnedBy(memberId)) throw invalid(CoffeeChatBannerExceptionCode.INVALID_IMAGE)
    }

    /** 현재 활성 기수를 읽고, 요청자가 그 기수에서 배너를 관리할 수 있는지 확인한다. */
    private fun manageableCohortId(memberId: MemberId): CohortId {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        managerVerifier.requireManager(memberId, cohortId)
        return cohortId
    }

    private fun invalid(code: CoffeeChatBannerExceptionCode) = InvalidCoffeeChatBannerException(code)
}
