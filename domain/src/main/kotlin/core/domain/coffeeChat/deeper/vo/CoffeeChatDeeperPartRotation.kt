package core.domain.coffeeChat.deeper.vo

import core.domain.member.enums.MemberPart

/**
 * 열어둔 디퍼 목록의 "전체" 조회에서 파트를 번갈아 노출하는 순서(기획 확정값).
 *
 * 디자인 → iOS → Android → 웹 → 서버 순으로 한 명씩 돌아가며 노출하고, 인원이 소진된 파트는 건너뛴다.
 * 예) 디자인 3명, iOS 1명, 서버 2명이면 디자인1 → iOS1 → 서버1 → 디자인2 → 서버2 → 디자인3.
 *
 * 기획에 없어 기술적 기본값으로 둔 것
 * - 파트 안에서의 순서: 회원 ID 오름차순. 페이지를 넘겨도 순서가 이어지도록 고정된 값이면 되고, 기획이 정해지면 바꾼다.
 * - 파트가 없는 회원(미배정): 목록에서 빼지 않고 다섯 파트 뒤의 여섯 번째 묶음으로 돌린다.
 *   운영진이 회원 관리에서 파트를 미배정으로 바꿔도 기수 소속·역할·활동 상태는 그대로라 현재 기수 활동 회원으로 남고,
 *   명함을 등록하고 커피챗을 열 수 있다. 숨기면 본인은 열어 두었는데 누구에게도 보이지 않게 된다.
 *   노출 여부와 위치는 사용자 결정 항목이다.
 */
object CoffeeChatDeeperPartRotation {
    val ORDER: List<MemberPart> =
        listOf(MemberPart.DESIGN, MemberPart.IOS, MemberPart.ANDROID, MemberPart.WEB, MemberPart.SERVER)
}
