package core.domain.rollingPaper.service

/**
 * 받는 사람 이름 정규화·검증. "롤페와 함께 초대장 보내기"(#832)에서 보낸 사람이 입력한 이름을 다룬다.
 *
 * - 저장(반환)값은 **앞뒤 공백 제거만** 한다(전각 공백 U+3000 포함). 보이지 않는 문자는 지우지 않는다.
 *   U+200D(ZWJ) 등이 합성 이모지(👨‍👩‍👧)를 잇는 문자라, 지우면 이모지가 쪼개지기 때문이다.
 * - 길이(1~10 코드포인트)는 앞뒤 공백을 제거한 값 기준으로 센다([String.codePointCount] — FE 의 Array.from 과 같은 기준).
 * - 줄바꿈·탭·기타 제어문자(Cc)와 유니코드 줄/문단 구분자(U+2028·U+2029)가 가운데 남아 있으면 거부한다.
 * - 보이지 않는 문자([INVISIBLE])와 공백만 남으면 거부한다(길이 계산·저장값에는 쓰지 않는다). 내부 공백은 유지한다.
 * - 위반 시 [IllegalArgumentException] 을 던진다(호출 측이 400-07 로 매핑한다 — 도메인은 application 예외를 참조하지 않는다).
 */
object RollingPaperRecipientName {
    const val MAX_LENGTH = 10

    // 보이지 않는 문자: ZWSP, ZWNJ, ZWJ, WORD JOINER, BOM, 한글 채움, 한글 옛 채움, 점자 공백.
    private val INVISIBLE =
        setOf('​', '‌', '‍', '⁠', '﻿', 'ㅤ', 'ᅟ', '⠀')

    /** 정규화한 이름(앞뒤 공백만 제거)을 돌려준다. 규칙을 어기면 [IllegalArgumentException]. */
    fun normalize(raw: String): String {
        val trimmed = raw.trim() // Char.isWhitespace 기준(U+3000·개행·탭 끝 공백 포함)
        require(trimmed.isNotEmpty()) { "받는 사람 이름이 비어 있습니다" }
        require(trimmed.none { Character.isISOControl(it) || it == ' ' || it == ' ' }) {
            "받는 사람 이름에 줄바꿈·탭·제어문자가 있습니다"
        }
        // 공백·보이지 않는 문자를 뺀 '보이는' 글자가 하나라도 있어야 한다(" "·ZWSP 섞인 이름 거부). 저장값은 그대로 둬 내부 공백·합성 이모지 보존.
        require(trimmed.any { it !in INVISIBLE && !it.isWhitespace() }) { "받는 사람 이름이 보이지 않는 문자뿐입니다" }
        val length = trimmed.codePointCount(0, trimmed.length)
        require(length in 1..MAX_LENGTH) { "받는 사람 이름은 1~${MAX_LENGTH}자여야 합니다" }
        return trimmed
    }
}
