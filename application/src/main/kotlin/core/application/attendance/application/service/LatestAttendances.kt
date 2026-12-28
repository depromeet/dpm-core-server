package core.application.attendance.application.service

import core.domain.attendance.aggregate.Attendance
import core.domain.member.vo.MemberId

/** 한 세션의 살아 있는 기록에서 회원별 가장 최근 기록(attendance_id 최대)만 남긴다. 명단·집계와 같은 기준이다. */
internal fun List<Attendance>.latestByMember(): Map<MemberId, Attendance> =
    sortedBy { it.id?.value ?: Long.MIN_VALUE }.associateBy { it.memberId }
