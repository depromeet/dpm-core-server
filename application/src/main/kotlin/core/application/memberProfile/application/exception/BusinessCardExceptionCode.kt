package core.application.memberProfile.application.exception

import core.application.common.exception.ExceptionCode
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import org.springframework.http.HttpStatus

enum class BusinessCardExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_AFFILIATION(
        HttpStatus.BAD_REQUEST,
        "BUSINESS_CARD-400-01",
        "소속명은 소속 유형과 함께 입력해야 하고 ${BusinessCard.MAX_AFFILIATION_NAME_LENGTH}자를 넘을 수 없습니다",
    ),
    INTRODUCTION_TOO_LONG(
        HttpStatus.BAD_REQUEST,
        "BUSINESS_CARD-400-02",
        "소개는 ${BusinessCard.MAX_INTRODUCTION_LENGTH}자를 넘을 수 없습니다",
    ),
    INVALID_INTEREST(
        HttpStatus.BAD_REQUEST,
        "BUSINESS_CARD-400-03",
        "관심사는 공백일 수 없고 ${BusinessCard.MAX_INTEREST_LENGTH}자를 넘을 수 없습니다",
    ),
    DUPLICATE_INTEREST(HttpStatus.BAD_REQUEST, "BUSINESS_CARD-400-04", "같은 관심사를 중복으로 포함할 수 없습니다"),
    TOO_MANY_INTERESTS(
        HttpStatus.BAD_REQUEST,
        "BUSINESS_CARD-400-05",
        "관심사는 최대 ${BusinessCard.MAX_INTEREST_COUNT}개까지 등록할 수 있습니다",
    ),
    BUSINESS_CARD_NOT_FOUND(HttpStatus.NOT_FOUND, "BUSINESS_CARD-404-01", "등록된 명함이 없습니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
