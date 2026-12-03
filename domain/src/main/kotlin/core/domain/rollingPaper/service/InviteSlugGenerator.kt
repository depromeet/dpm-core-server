package core.domain.rollingPaper.service

import java.security.SecureRandom

/**
 * 롤링페이퍼 초대링크용 slug 생성기.
 *
 * 소문자+숫자 [LENGTH]자. 테이블 정렬 규칙(utf8mb4_unicode_ci)이 대소문자를 구분하지 않으므로 소문자만 쓴다.
 * 36^16 ≈ 8e24 공간이라 충돌이 사실상 없어 재시도 루프는 두지 않는다(충돌 시 UNIQUE 위반으로 호출 측이 처리).
 */
object InviteSlugGenerator {
    const val LENGTH = 16
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
    private val random = SecureRandom()

    fun generate(): String =
        buildString(LENGTH) {
            repeat(LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        }
}
