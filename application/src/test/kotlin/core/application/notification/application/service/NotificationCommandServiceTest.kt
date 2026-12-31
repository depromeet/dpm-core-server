package core.application.notification.application.service

import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.vo.NotificationTokenId
import core.persistence.expo.ExpoPushClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

/**
 * 푸시 토큰 등록 시 한 기기(token)는 마지막 로그인 회원에게만 남는지 검증한다(#812).
 * 발송·태그 해석은 이 테스트와 무관해 mock 으로 둔다.
 */
class NotificationCommandServiceTest {
    private val port = FakeNotificationPort()
    private val service =
        NotificationCommandService(
            expoPushClient = mock(ExpoPushClient::class.java),
            notificationPersistencePort = port,
            notificationTargetResolver = mock(NotificationTargetResolver::class.java),
        )

    @Test
    fun `다른 회원이 같은 토큰을 등록하면 이전 회원 행은 지워지고 마지막 회원만 남는다`() {
        service.registerPushToken(MemberId(1), "T")
        service.registerPushToken(MemberId(2), "T")

        assertThat(port.rows).hasSize(1)
        assertThat(port.rows.single().memberId).isEqualTo(MemberId(2))
        assertThat(port.rows.single().token).isEqualTo("T")
    }

    @Test
    fun `같은 회원이 같은 토큰을 두 번 등록해도 행은 하나다`() {
        service.registerPushToken(MemberId(1), "T")
        service.registerPushToken(MemberId(1), "T")

        assertThat(port.rows.filter { it.token == "T" }).hasSize(1)
    }

    @Test
    fun `서로 다른 토큰은 중복 정리에 영향받지 않는다`() {
        service.registerPushToken(MemberId(1), "T1")
        service.registerPushToken(MemberId(2), "T2")

        assertThat(port.rows).hasSize(2)
        assertThat(port.rows.map { it.token }).containsExactlyInAnyOrder("T1", "T2")
    }

    @Test
    fun `중복 정리 후 현재 회원은 공유 기기 필터를 통과해 토큰을 받는다`() {
        service.registerPushToken(MemberId(1), "T")
        service.registerPushToken(MemberId(2), "T")

        assertThat(port.findTokensForRecipients(listOf(MemberId(2)))).containsExactly("T")
    }

    @Test
    fun `deletePushToken 은 본인 행만 지우고 같은 기기의 다른 회원 행은 보존한다`() {
        port.save(NotificationToken.create(MemberId(1), "T"))
        port.save(NotificationToken.create(MemberId(2), "T"))

        service.deletePushToken(MemberId(2), "T")

        assertThat(port.rows).hasSize(1)
        assertThat(port.rows.single().memberId).isEqualTo(MemberId(1))
    }

    private class FakeNotificationPort : NotificationPersistencePort {
        val rows = mutableListOf<NotificationToken>()
        private var seq = 0L

        override fun save(notificationToken: NotificationToken): NotificationToken {
            val saved =
                NotificationToken(
                    id = NotificationTokenId(++seq),
                    memberId = notificationToken.memberId,
                    token = notificationToken.token,
                )
            rows.add(saved)
            return saved
        }

        override fun findByMemberId(memberId: MemberId): List<NotificationToken> = rows.filter { it.memberId == memberId }

        override fun findByMemberIdAndToken(
            memberId: MemberId,
            token: String,
        ): NotificationToken? = rows.firstOrNull { it.memberId == memberId && it.token == token }

        override fun deleteByToken(token: String) {
            rows.removeAll { it.token == token }
        }

        override fun deleteByTokenExceptMember(
            token: String,
            memberId: MemberId,
        ) {
            rows.removeAll { it.token == token && it.memberId != memberId }
        }

        override fun deleteByMemberIdAndToken(
            memberId: MemberId,
            token: String,
        ) {
            rows.removeAll { it.memberId == memberId && it.token == token }
        }

        override fun deleteByIdAndMemberId(
            id: NotificationTokenId,
            memberId: MemberId,
        ): Int {
            val before = rows.size
            rows.removeAll { it.id == id && it.memberId == memberId }
            return before - rows.size
        }

        override fun deleteByMemberId(memberId: MemberId) {
            rows.removeAll { it.memberId == memberId }
        }

        override fun findById(id: NotificationTokenId): NotificationToken? = rows.firstOrNull { it.id == id }

        override fun findTokensForRecipients(memberIds: List<MemberId>): List<String> {
            val targets = memberIds.toSet()
            return rows
                .filter { it.memberId in targets }
                .map { it.token }
                .distinct()
                .filter { token -> rows.none { it.token == token && it.memberId !in targets } }
        }

        override fun findByMemberIdIn(memberIds: List<MemberId>): List<NotificationToken> {
            val targets = memberIds.toSet()
            return rows.filter { it.memberId in targets }
        }
    }
}
