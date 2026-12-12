package core.persistence.rollingPaper.repository

import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name

/** 보낸 글은 남기고 참여자를 삭제해 수신자에게 작성자가 익명으로 표시되게 한다. */
internal fun DSLContext.deleteRollingPaperParticipant(owner: Condition) {
    val rollingPaperMemberId =
        select(field(name("rolling_paper_member_id"), Long::class.java))
            .from(DSL.table("rolling_paper_members"))
            .where(owner)
            .forUpdate()
            .fetchOne(field(name("rolling_paper_member_id"), Long::class.java))
    if (rollingPaperMemberId != null) {
        // 신고(#772) 정리: 지워질 '받은 롤페'에 달린 신고 + 이 참여자가 한 신고. 롤페·참여자 행보다 먼저 지운다.
        deleteFrom(DSL.table("rolling_paper_reports"))
            .where(
                field(name("reporter_id"), Long::class.java).eq(rollingPaperMemberId)
                    .or(
                        field(name("rolling_paper_id"), Long::class.java).`in`(
                            DSL.select(field(name("rolling_paper_id"), Long::class.java))
                                .from(DSL.table("rolling_papers"))
                                .where(field(name("receiver_id"), Long::class.java).eq(rollingPaperMemberId)),
                        ),
                    ),
            ).execute()
        deleteFrom(DSL.table("rolling_papers"))
            .where(field(name("receiver_id"), Long::class.java).eq(rollingPaperMemberId))
            .execute()
        deleteFrom(DSL.table("rolling_paper_members"))
            .where(field(name("rolling_paper_member_id"), Long::class.java).eq(rollingPaperMemberId))
            .execute()
    }
}
