package core.persistence.coffeeChat.request.repository

import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUESTS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUEST_ROUNDS
import org.jooq.dsl.tables.references.COFFEE_CHAT_TALK_MENU_SELECTIONS

/**
 * 회원을 영구 삭제하기 전에 그 회원이 보냈거나 받은 커피챗 신청과 회차, 그 신청에 남은 토크 메뉴 선택 기록을 모두 지운다.
 *
 * 신청에는 두 회원의 이야기·오픈채팅 링크가 함께 들어 있고, 한쪽이 사라진 신청은 더 진행할 수 없으므로 통째로 지운다.
 * 토크 메뉴 선택 기록은 신청에 딸린 기록이라 두 참여자의 것을 함께 지운다(남은 상대의 선택 기록도 가리킬 신청이 없어진다).
 * 신청·회차·선택 기록 테이블의 외래키는 ON DELETE CASCADE 가 아니라서, 이 정리를 하지 않으면 회원 행 삭제가 외래키에 막힌다.
 *
 * 호출자는 삭제할 회원 행을 먼저 잠근 상태여야 한다(MemberPurgeService, MemberDeletionService).
 * 신청 생성도 두 회원 행을 잠근 뒤에 신청을 넣으므로, 이 조회와 삭제 사이에 이 회원의 새 신청이 끼어들지 않는다.
 * 토크 메뉴 선택·해제도 두 당사자의 회원 행을 잠근 뒤에 기록을 바꾸므로, 삭제 도중에 새 선택 기록이 끼어들지 않는다.
 * 보낸 신청과 받은 신청을 각자의 인덱스로 따로 찾고 PK 로 지워 다른 회원의 신청 행에는 잠금이 걸리지 않게 한다.
 */
internal fun DSLContext.deleteCoffeeChatRequestsOfMember(memberId: Long) {
    val sent =
        select(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .from(COFFEE_CHAT_REQUESTS)
            .where(COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID.eq(memberId))
            .fetch(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
    val received =
        select(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .from(COFFEE_CHAT_REQUESTS)
            .where(COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID.eq(memberId))
            .fetch(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
    val requestIds = (sent + received).filterNotNull().distinct().sorted()
    if (requestIds.isEmpty()) return
    // 자식(토크 메뉴 선택 기록, 회차)부터 지운다.
    deleteFrom(COFFEE_CHAT_TALK_MENU_SELECTIONS)
        .where(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_REQUEST_ID.`in`(requestIds))
        .execute()
    deleteFrom(COFFEE_CHAT_REQUEST_ROUNDS)
        .where(COFFEE_CHAT_REQUEST_ROUNDS.COFFEE_CHAT_REQUEST_ID.`in`(requestIds))
        .execute()
    deleteFrom(COFFEE_CHAT_REQUESTS)
        .where(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.`in`(requestIds))
        .execute()
}
