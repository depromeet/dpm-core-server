package core.domain.notification.push.vo

import java.security.MessageDigest

/**
 * 기기별 발송 행에서 기기를 구분하는 값. 토큰 원문 대신 SHA-256 해시(16진수 64자)를 쓴다.
 *
 * 토큰 행의 ID 가 아니라 토큰 값으로 구분한다. 로그아웃 후 다시 로그인하면 같은 기기라도 토큰 행이 새로 생기는데,
 * 값으로 구분해야 이미 접수된 기기에 다시 보내지 않는다.
 */
object InboxPushDeviceToken {
    fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
