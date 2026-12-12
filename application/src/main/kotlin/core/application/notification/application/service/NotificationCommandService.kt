package core.application.notification.application.service

import core.application.notification.application.exception.NotificationTokenNotFoundException
import core.domain.member.aggregate.InviteTagSpec
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.enums.NotificationMessageType
import core.domain.notification.port.inbound.NotificationCommandUseCase
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.persistence.expo.ExpoPriority
import core.persistence.expo.ExpoPushClient
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class NotificationCommandService(
    private val expoPushClient: ExpoPushClient,
    private val notificationPersistencePort: NotificationPersistencePort,
    private val notificationTargetResolver: NotificationTargetResolver,
) : NotificationCommandUseCase {
    companion object {
        private val logger = LoggerFactory.getLogger(NotificationCommandService::class.java)

        /**
         * Expo data 에 항상 NotificationMessageType 이름을 type 으로 넣는다.
         * 호출부에서 넘긴 sessionId / announcementId / afterPartyId 등은 그대로 유지한다.
         */
        fun mergePushData(
            messageType: NotificationMessageType,
            data: Map<String, Any>?,
        ): Map<String, Any> =
            buildMap {
                data?.let { putAll(it) }
                put("type", messageType.name)
            }
    }

    @Transactional
    override fun registerPushToken(
        memberId: MemberId,
        token: String,
    ): NotificationToken {
        // 한 기기(token)가 다른 계정에 남아 있으면 지운다. 마지막으로 로그인한 회원만 그 기기로 개인 푸시를 받는다.
        notificationPersistencePort.deleteByTokenExceptMember(token, memberId)

        val existingToken =
            notificationPersistencePort.findByMemberIdAndToken(memberId, token)
        if (existingToken != null) {
            return existingToken
        }
        val notificationToken = NotificationToken.create(memberId = memberId, token = token)
        return notificationPersistencePort.save(notificationToken)
    }

    @Transactional
    override fun deletePushToken(
        memberId: MemberId,
        token: String,
    ) {
        val existingToken =
            notificationPersistencePort.findByMemberIdAndToken(memberId, token)
                ?: throw NotificationTokenNotFoundException()
        notificationPersistencePort.deleteByToken(token)
    }

    @Transactional
    override fun deleteAllPushTokens(memberId: MemberId) {
        val tokens = notificationPersistencePort.findByMemberId(memberId)
        if (tokens.isNotEmpty()) {
            notificationPersistencePort.deleteByMemberId(memberId)
        } else {
            throw NotificationTokenNotFoundException()
        }
    }

    fun sendPushNotification(
        memberId: MemberId,
        messageType: NotificationMessageType,
        variables: Map<String, Any> = emptyMap(),
        data: Map<String, Any>? = null,
    ) {
        val (title, body) = messageType.formatWithTitle(variables)
        sendPushNotificationInternal(memberId, title, body, mergePushData(messageType, data))
    }

    fun sendCustomPushNotification(
        memberId: MemberId,
        title: String,
        body: String,
        data: Map<String, Any>? = null,
    ) {
        sendPushNotificationInternal(memberId, title, body, data)
    }

    @Async
    override fun sendCustomPushNotificationToMembers(
        memberIds: List<MemberId>,
        title: String,
        body: String,
        data: Map<String, Any>?,
    ) {
        sendPushNotificationInternalToMembers(memberIds, title, body, data, ExpoPriority.NORMAL)
    }

    @Async
    override fun sendPushNotificationToMembers(
        memberIds: List<MemberId>,
        messageType: NotificationMessageType,
        variables: Map<String, Any>,
        data: Map<String, Any>?,
    ) {
        val (title, body) = messageType.formatWithTitle(variables)

        sendPushNotificationInternalToMembers(
            memberIds,
            title,
            body,
            mergePushData(messageType, data),
            ExpoPriority.NORMAL,
        )
    }

    fun sendCustomPushNotificationByTags(
        tags: List<InviteTagSpec>,
        title: String,
        body: String,
        data: Map<String, Any>? = null,
    ): Int {
        val memberIds = notificationTargetResolver.resolve(tags)
        if (memberIds.isEmpty()) return 0

        sendCustomPushNotificationToMembers(memberIds, title, body, data)
        return memberIds.size
    }

    fun sendPushNotificationByTags(
        tags: List<InviteTagSpec>,
        messageType: NotificationMessageType,
        variables: Map<String, Any> = emptyMap(),
        data: Map<String, Any>? = null,
    ): Int {
        val memberIds = notificationTargetResolver.resolve(tags)
        if (memberIds.isEmpty()) return 0

        sendPushNotificationToMembers(memberIds, messageType, variables, data)
        return memberIds.size
    }

    private fun sendPushNotificationInternal(
        memberId: MemberId,
        title: String,
        body: String,
        data: Map<String, Any>?,
    ) {
        val tokens: List<NotificationToken> =
            notificationPersistencePort.findByMemberId(memberId)

        tokens.forEach { pushToken ->
            expoPushClient.send(
                token = pushToken.token,
                title = title,
                body = body,
                data = data,
                priority = ExpoPriority.NORMAL,
            )
        }

        logger.info("Push notifications sent to ${tokens.size} device(s) for member ${memberId.value}")
    }

    private fun sendPushNotificationInternalToMembers(
        memberIds: List<MemberId>,
        title: String,
        body: String,
        data: Map<String, Any>? = null,
        expoPriority: ExpoPriority = ExpoPriority.NORMAL,
    ) {
        if (memberIds.isEmpty()) {
            logger.error("알림 발송에 입력된 멤버 수가 0명입니다.")
            return
        }

        val allTokens = notificationPersistencePort.findByMemberIdIn(memberIds).map { it.token }

        if (allTokens.isEmpty()) {
            logger.error("조회된 토큰이 없습니다.")
            return
        }

        expoPushClient.sendBatch(
            tokens = allTokens,
            title = title,
            body = body,
            data = data,
            priority = expoPriority,
        )
    }
}
