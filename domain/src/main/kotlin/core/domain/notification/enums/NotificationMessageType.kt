package core.domain.notification.enums

enum class NotificationMessageType(
    val title: String,
    val bodyTemplate: String,
    val description: String,
) {
    SESSION_START_SOON(
        title = "세션 시작 30분 전 알림",
        bodyTemplate = "{title} 세션이 30분 후 시작됩니다!",
        description = "세션 시작 30분 전 알림",
    ),
    SESSION_STARTED(
        title = "세션 시작",
        bodyTemplate = "{title} 세션이 시작되었습니다. 출석해주세요!",
        description = "세션 시작 시 알림",
    ),
    ANNOUNCEMENT_NEW(
        title = "새로운 공지가 등록됐어요.",
        bodyTemplate = "{title}",
        description = "새 공지사항 등록 시 알림",
    ),
    AFTER_PARTY_INVITATION(
        title = "새로운 회식이 열렸어요.",
        bodyTemplate = "{title}",
        description = "회식 생성 시 디퍼 알림 발송",
    ),
    AFTER_PARTY_REMIND(
        title = "회식에 참여 여부를 남기지 않았어요.",
        bodyTemplate = "{title}",
        description = "회식 미제출자 리마인드 알림",
    ),
    ANNOUNCEMENT_REMIND(
        title = "아직 읽지 않은 공지가 있어요.",
        bodyTemplate = "{title}",
        description = "공지 미열람자 리마인드 알림",
    ),
    ASSIGNMENT_NEW(
        title = "새로운 과제가 등록됐어요.",
        bodyTemplate = "{title}",
        description = "과제 등록 시 알림",
    ),
    ASSIGNMENT_SUBMIT_REQUEST(
        title = "아직 제출하지 않은 과제가 있어요.",
        bodyTemplate = "{title}",
        description = "과제 미제출자 제출요청 알림",
    ),
    ASSIGNMENT_SUBMIT_REQUEST_TO_MEMBERS(
        title = "과제를 제출해주세요!",
        bodyTemplate = "{title}",
        description = "선택한 멤버 과제 제출요청 알림",
    ),
    ASSIGNMENT_DUE_24H(
        title = "과제 제출까지 하루 남았어요.",
        bodyTemplate = "잊으신 건 아니죠? 내일 이 시간은 과제 제출 마감이에요. 미리 확인해 보세요!",
        description = "과제 제출 24시간 전 알림",
    ),
    ASSIGNMENT_DUE_12H(
        title = "과제 제출까지 하루도 남지 않았어요.",
        bodyTemplate = "아직 과제를 작성 중이신가요? 12시간 뒤면 제출 창이 닫히니 조금만 더 힘내세요!",
        description = "과제 제출 12시간 전 알림",
    ),
    ASSIGNMENT_DUE_1H(
        title = "제출까지 한시간도 남지 않았어요",
        bodyTemplate = "지금 바로 제출하지 않으면 링크가 막혀요! 완성한 과제를 확인해주세요!",
        description = "과제 제출 1시간 전 알림",
    ),
    ATTENDANCE_STARTED(
        title = "출석체크가 시작됐어요.",
        bodyTemplate = "코드를 확인하고 출석을 완료해주세요.",
        description = "출석체크 시작 시 알림",
    ),
    SESSION_DAY_BEFORE(
        title = "내일 진행되는 세션 정보를 확인해주세요.",
        bodyTemplate = "{title}",
        description = "세션 24시간 전 알림",
    ),
    ABSENCE_REASON_SUBMITTED(
        title = "새로운 결석 사유서가 제출됐어요.",
        bodyTemplate = "{name}님이 {week}주차 결석 사유서를 제출했어요.",
        description = "결석 사유서 제출 시 운영진·코어 알림",
    ),
    ABSENCE_REASON_APPROVED(
        title = "결석 사유서가 승인됐어요.",
        bodyTemplate = "{week}주차 세션의 출석이 인정결석으로 변경됐어요.",
        description = "결석 사유서 승인(출석 인정) 시 제출자 알림",
    ),
    ABSENCE_REASON_LATE_APPROVED(
        title = "결석 사유서가 승인됐어요.",
        bodyTemplate = "{week}주차 세션의 출석이 지각으로 인정됐어요.",
        description = "결석 사유서 승인(지각 인정) 시 제출자 알림",
    ),
    ABSENCE_REASON_LIMIT_EXCEEDED(
        title = "결석 사유서가 확인됐어요.",
        bodyTemplate = "지각 인정 횟수를 모두 사용해 {week}주차 세션은 결석으로 처리됐어요.",
        description = "결석 사유서 승인(지각 인정 한도 초과로 결석) 시 제출자 알림",
    ),
    ABSENCE_REASON_REJECTED(
        title = "결석 사유서가 반려됐어요.",
        bodyTemplate = "{week}주차 세션의 결석 사유서를 확인해주세요.",
        description = "결석 사유서 반려 시 제출자 알림",
    ),
    SESSION_FEEDBACK_OPENED(
        title = "세션 피드백이 시작됐어요.",
        bodyTemplate = "{title} 세션은 어떠셨나요? 피드백을 남겨주세요!",
        description = "세션 피드백 수집 기간 중 아직 알림을 받지 않은 작성 대상자에게 발송",
    ),
    ROLLING_PAPER_RECEIVED(
        title = "새 롤링페이퍼가 도착했어요",
        bodyTemplate = "지금 바로 확인해보세요!",
        description = "롤링페이퍼를 받았을 때 받는 회원(현재 기수 디퍼)에게 발송",
    ),
    ROLLING_PAPER_REPLIED(
        title = "내 롤링페이퍼에 답변이 달렸어요",
        bodyTemplate = "어떤 답장이 왔는지 확인해보세요!",
        description = "내가 쓴 롤링페이퍼에 답장이 달렸을 때 받는 회원(현재 기수 디퍼)에게 발송",
    ),
    ROLLING_PAPER_TEAM_NUDGE(
        title = "우리 팀 절반 이상이 롤링페이퍼를 썼어요!",
        bodyTemplate = "나도 팀원에게 롤링페이퍼를 써볼까요?",
        description = "같은 팀원에게 롤링페이퍼를 쓴 팀원이 절반(올림) 이상이 되면 아직 안 쓴 팀원에게 발송(팀당 1회)",
    ),
    MEETUP_FIRST_JOIN_NO_CHAT(
        title = "모임에 첫 참여자가 생겼어요!",
        bodyTemplate = "'{title}'에 첫 번째 참여자가 함께해요. 오픈채팅 링크를 등록해 연락처를 공유해보세요.",
        description = "오픈채팅 미등록 상태에서 첫 참여자가 들어왔을 때 개설자에게 발송",
    ),
    MEETUP_FIRST_JOIN_WITH_CHAT(
        title = "모임에 첫 참여자가 생겼어요!",
        bodyTemplate = "'{title}'에 첫 번째 참여자가 함께해요.",
        description = "오픈채팅이 이미 등록된 상태에서 첫 참여자가 들어왔을 때 개설자에게 발송",
    ),
    MEETUP_OPEN_CHAT_REGISTERED(
        title = "오픈채팅 링크가 등록됐어요",
        bodyTemplate = "'{title}' 모임의 오픈채팅에 참여해 보세요!",
        description = "개설자가 오픈채팅 링크를 최초로 등록했을 때 현재 참여자(개설자 제외)에게 발송",
    ),
    MEETUP_SCHEDULE_CHANGED(
        title = "모임 일정·장소가 변경됐어요",
        bodyTemplate = "{meetAt}, {placeName}로 변경됐어요.",
        description = "모임 일정 또는 장소가 변경됐을 때 현재 참여자(개설자 제외)에게 발송",
    ),
    MEETUP_CANCELED(
        title = "모임이 취소됐어요",
        bodyTemplate = "'{title}' 모임이 취소됐어요.",
        description = "개설자가 모임을 전체 취소했을 때 취소 직전 참여자(개설자 제외)에게 발송",
    ),
    MEETUP_PARTICIPANT_CANCELED(
        title = "참여자가 모임을 취소했어요",
        bodyTemplate = "{name}님이 참여를 취소했어요. 지금 {currentCount}/{capacity}명이에요.",
        description = "참여자가 자기 참여를 취소했을 때 개설자에게 발송",
    ),
    ;

    fun format(variables: Map<String, Any>): String {
        var result = bodyTemplate
        variables.forEach { (key, value) ->
            result = result.replace("{$key}", value.toString())
        }

        val unresolvedPlaceholders = Regex("\\{\\w+}").findAll(result).map { it.value }.toList()
        require(unresolvedPlaceholders.isEmpty()) {
            "미치환 플레이스홀더가 남아있습니다: $unresolvedPlaceholders (messageType=$name)"
        }

        return result
    }

    fun formatWithTitle(variables: Map<String, Any>): Pair<String, String> {
        var formattedTitle = title
        variables.forEach { (key, value) ->
            formattedTitle = formattedTitle.replace("{$key}", value.toString())
        }
        return formattedTitle to format(variables)
    }
}
