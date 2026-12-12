package core.application.rollingPaper.domain

import core.domain.rollingPaper.service.InviteSlugGenerator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InviteSlugGeneratorTest {
    @Test
    fun `소문자와 숫자로만 이루어진 16자를 만든다`() {
        repeat(1000) {
            val slug = InviteSlugGenerator.generate()
            assertThat(slug).matches("^[a-z0-9]{16}$")
        }
    }

    @Test
    fun `생성할 때마다 다른 값을 만든다`() {
        val slugs = (1..1000).map { InviteSlugGenerator.generate() }.toSet()

        // 36^16 공간이라 1000개 모두 고유해야 한다.
        assertThat(slugs).hasSize(1000)
    }
}
