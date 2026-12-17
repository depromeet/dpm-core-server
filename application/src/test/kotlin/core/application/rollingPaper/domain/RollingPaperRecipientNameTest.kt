package core.application.rollingPaper.domain

import core.domain.rollingPaper.service.RollingPaperRecipientName
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class RollingPaperRecipientNameTest {
    @Test
    fun `앞뒤 공백만 제거하고 가운데 공백과 보이지 않는 문자는 보존한다`() {
        assertThat(RollingPaperRecipientName.normalize("  홍길동  ")).isEqualTo("홍길동")
        assertThat(RollingPaperRecipientName.normalize("　홍 길동　")).isEqualTo("홍 길동")
    }

    @Test
    fun `합성 이모지(ZWJ)가 든 이름은 쪼개지지 않고 그대로 보존된다`() {
        val family = "👨‍👩‍👧" // 👨‍👩‍👧 (사람3 + ZWJ2 = 5 코드포인트)

        val normalized = RollingPaperRecipientName.normalize(family)

        assertThat(normalized).isEqualTo(family)
        assertThat(normalized).contains("‍")
        assertThat(RollingPaperRecipientName.normalize("가$family")).isEqualTo("가$family")
    }

    @Test
    fun `이모지 포함 10 코드포인트는 허용하고 11 코드포인트는 거부한다`() {
        val ten = "가나다라마바사아자🎄" // 9 글자 + 이모지 1 = 10 코드포인트
        assertThat(ten.codePointCount(0, ten.length)).isEqualTo(10)
        assertThat(RollingPaperRecipientName.normalize(ten)).isEqualTo(ten)

        val eleven = "가나다라마바사아자차🎄" // 11 코드포인트
        assertThatThrownBy { RollingPaperRecipientName.normalize(eleven) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `공백만·전각 공백만이면 거부한다`() {
        assertThatThrownBy { RollingPaperRecipientName.normalize("   ") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { RollingPaperRecipientName.normalize("　　") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `보이지 않는 문자만 남으면(ZWSP 등) 거부한다`() {
        assertThatThrownBy { RollingPaperRecipientName.normalize("​‌﻿") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `보이지 않는 문자와 공백만 섞여 있으면 거부한다`() {
        // 양 끝이 ZWSP라 trim 으로 안 지워지고, 가운데 일반 공백은 INVISIBLE 에도 없어 과거엔 통과하던 케이스
        assertThatThrownBy { RollingPaperRecipientName.normalize("​ ​") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { RollingPaperRecipientName.normalize("​　​") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `가운데 줄바꿈·탭·제어문자가 있으면 거부한다`() {
        assertThatThrownBy { RollingPaperRecipientName.normalize("홍\n길동") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { RollingPaperRecipientName.normalize("홍\t길동") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `가운데 유니코드 줄·문단 구분자(U+2028·U+2029)가 있으면 거부한다`() {
        // trim·isISOControl 모두 통과해 과거엔 허용되던 케이스
        assertThatThrownBy { RollingPaperRecipientName.normalize("홍 길동") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { RollingPaperRecipientName.normalize("홍 길동") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `가운데 일반 공백은 허용한다`() {
        assertThat(RollingPaperRecipientName.normalize("홍 길동")).isEqualTo("홍 길동")
    }
}
