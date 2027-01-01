package core.application.coffeeChat.request.application.service

import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.REQUEST_KEY
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant

class CoffeeChatRequestCommandServiceTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val service = fixture.commandService
    private val requester = fixture.deeper(1)
    private val target = fixture.deeper(2)

    @Test
    fun `신청하면 대기 상태의 신청과 1회차 제안이 현재 기수로 저장된다`() {
        val result = service.create(requester, body())

        assertThat(result.created).isTrue()
        val saved = fixture.requests.all().single()
        assertThat(saved.requesterId).isEqualTo(requester)
        assertThat(saved.receiverId).isEqualTo(target)
        assertThat(saved.cohortId).isEqualTo(CoffeeChatRequestTestFixture.COHORT)
        assertThat(saved.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(saved.statusChangedAt).isEqualTo(NOW)
        assertThat(saved.requestedAt).isEqualTo(NOW)
        assertThat(saved.story).isEqualTo(STORY)
        assertThat(saved.openChatUrl.value).isEqualTo(OPEN_CHAT_URL)
        assertThat(saved.requestKey).isNull()
        // 최초 회차: 제안자는 신청자, 응답자는 상대, 후보 일시는 보낸 순서 그대로, 응답 기한은 신청 시각 + 7일.
        assertThat(saved.currentRoundNo).isEqualTo(1)
        assertThat(saved.responseDueAt).isEqualTo(NOW.plus(Duration.ofDays(7)))
        assertThat(saved.firstRound.roundNo).isEqualTo(1)
        assertThat(saved.firstRound.proposerId).isEqualTo(requester)
        assertThat(saved.firstRound.responderId).isEqualTo(target)
        assertThat(saved.firstRound.firstProposedAt).isEqualTo(Instant.parse("2027-01-04T10:00:00Z"))
        assertThat(saved.firstRound.secondProposedAt).isEqualTo(Instant.parse("2027-01-04T11:00:00Z"))
        assertThat(saved.firstRound.responseDueAt).isEqualTo(saved.responseDueAt)
    }

    @Test
    fun `신청자가 QA 계정이면 신청에 남기고 상대가 QA 계정인 것은 남기지 않는다`() {
        fixture.memberRow(1, testAccount = true)
        service.create(requester, body())
        service.create(target, body(receiverMemberId = 1))

        val (fromTestAccount, toTestAccount) = fixture.requests.all()
        assertThat(fromTestAccount.requesterIsTestAccount).isTrue()
        assertThat(toTestAccount.requesterIsTestAccount).isFalse()
        // 로그에 남을 수 있는 문자열에는 QA 여부가 없다.
        assertThat(fromTestAccount.toString()).doesNotContainIgnoringCase("testAccount")
    }

    @Test
    fun `재전송은 신청할 때 남긴 QA 여부를 바꾸지 않는다`() {
        fixture.memberRow(1, testAccount = true)
        val created = service.create(requester, body(requestKey = REQUEST_KEY))
        fixture.memberRow(1, testAccount = false)

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(created.response)
        assertThat(fixture.requests.all().single().requesterIsTestAccount).isTrue()
    }

    @Test
    fun `응답에는 신청 완료 화면에 필요한 값이 담긴다`() {
        val response = service.create(requester, body()).response

        assertThat(response.requestId).isEqualTo(fixture.requests.all().single().requireId().value)
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(response.requestedAt).isEqualTo(NOW)
        assertThat(response.responseDueAt).isEqualTo(Instant.parse("2027-01-05T03:00:00Z"))
        assertThat(response.receiver.memberId).isEqualTo(2L)
        assertThat(response.receiver.name).isEqualTo("디퍼2")
        assertThat(response.receiver.part).isEqualTo(MemberPart.SERVER)
        assertThat(response.firstProposedAt).isEqualTo(Instant.parse("2027-01-04T10:00:00Z"))
        assertThat(response.secondProposedAt).isEqualTo(Instant.parse("2027-01-04T11:00:00Z"))
        assertThat(response.place.name).isEqualTo(CoffeeChatRequestTestFixture.PLACE_NAME)
        assertThat(response.place.address).isEqualTo(CoffeeChatRequestTestFixture.PLACE_ADDRESS)
        assertThat(response.place.naverMapUrl).isEqualTo(CoffeeChatRequestTestFixture.PLACE_MAP_URL)
        assertThat(response.story).isEqualTo(STORY)
        // 오픈채팅 링크는 응답 어디에도 없다.
        assertThat(response.toString()).doesNotContain("open.kakao.com")
    }

    @Test
    fun `후보 일시는 어떤 오프셋으로 보내도 같은 순간으로 저장하고 보낸 순서를 유지한다`() {
        // 20:00 KST 를 UTC 로, 19:00 KST 를 KST 로 보낸다. 순서는 바꾸지 않는다.
        service.create(requester, body(firstProposedAt = "2027-01-04T11:00:00Z", secondProposedAt = MONDAY_19))

        val round = fixture.requests.all().single().firstRound
        assertThat(round.firstProposedAt).isEqualTo(Instant.parse("2027-01-04T11:00:00Z"))
        assertThat(round.secondProposedAt).isEqualTo(Instant.parse("2027-01-04T10:00:00Z"))
    }

    @Test
    fun `두 회원 행을 ID 오름차순으로 잠근 뒤에만 조회하고 저장한다`() {
        val bigger = fixture.deeper(5)

        // 신청자 ID 가 더 커도 작은 ID 부터 잠근다.
        service.create(bigger, body(receiverMemberId = 2))

        assertThat(fixture.events.take(2)).containsExactly("lock:2", "lock:5")
        assertThat(fixture.events.drop(2)).noneMatch { it.startsWith("lock:") }
        assertThat(fixture.events.last()).isEqualTo("save:5->2")
        // 판정에 쓰는 조회는 모두 잠금 뒤에 일어난다.
        assertThat(fixture.deepers.eligibilityChecks).containsExactly(5L, 2L)
        assertThat(fixture.events.indexOf("history:5->2")).isGreaterThan(1)
    }

    @Test
    fun `이야기는 공백만으로 보낼 수 없고 코드포인트 300자까지 받는다`() {
        listOf("", " ", "\n\t ", "가".repeat(301), "😀".repeat(301)).forEach { story ->
            assertThat(codeOf { service.create(requester, body(story = story)) })
                .describedAs("story length=${story.length}")
                .isEqualTo("COFFEE_CHAT_REQUEST-400-01")
        }
        assertThat(fixture.requests.all()).isEmpty()

        // 짝이 없는 서로게이트는 저장할 수 없는 글자다. 길이와 무관하게 거절한다.
        listOf("\uD83D", "안녕\uD83D하세요", "\uDE00안녕하세요", "안녕\uDE00\uD83D", "😀\uD83D").forEach { story ->
            assertThat(codeOf { service.create(requester, body(story = story)) })
                .describedAs("unpaired surrogate")
                .isEqualTo("COFFEE_CHAT_REQUEST-400-01")
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.events).isEmpty()

        // 이모지는 UTF-16 으로 두 칸이지만 한 글자로 센다. 300개(600칸)는 통과한다.
        listOf("a", "가".repeat(300), "😀".repeat(300), "  앞뒤 공백도 그대로 저장한다  ").forEachIndexed { index, story ->
            val receiver = fixture.deeper(10L + index)
            fixture.clock.now = NOW.plusSeconds(index.toLong())
            fixture.requests.all().forEach {
                fixture.requests.changeStatus(it.requireId(), CoffeeChatRequestStatus.WITHDRAWN, NOW)
            }
            service.create(requester, body(receiverMemberId = receiver.value, story = story))
            assertThat(fixture.requests.all().last().story).isEqualTo(story)
        }
    }

    @Test
    fun `두 후보 일시가 같으면 400 이다`() {
        assertThat(codeOf { service.create(requester, body(firstProposedAt = MONDAY_19, secondProposedAt = MONDAY_19)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-400-04")
        // 표기가 달라도 같은 순간이면 같은 일시다.
        assertThat(
            codeOf {
                service.create(requester, body(firstProposedAt = MONDAY_19, secondProposedAt = "2027-01-04T10:00:00Z"))
            },
        ).isEqualTo("COFFEE_CHAT_REQUEST-400-04")
    }

    @Test
    fun `후보 일시 형식이 틀리거나 오프셋이 없으면 400 이다`() {
        listOf(
            "2027-01-04T19:00:00",
            "2027-01-04",
            "2027-01-04 19:00:00+09:00",
            "내일 저녁 7시",
            "",
            "1767520800",
            "+10000-01-04T19:00:00+09:00",
            "2027-01-04T19:00:00+09:00" + " ".repeat(40),
        ).forEach { text ->
            assertThat(codeOf { service.create(requester, body(firstProposedAt = text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-02")
            assertThat(codeOf { service.create(requester, body(secondProposedAt = text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-02")
        }
    }

    @Test
    fun `후보 일시는 30분 단위여야 하고 초 아래 값이 있으면 안 된다`() {
        listOf(
            "2027-01-04T19:10:00+09:00",
            "2027-01-04T19:29:59+09:00",
            "2027-01-04T19:00:01+09:00",
            "2027-01-04T19:00:00.000000001+09:00",
            "2027-01-04T19:00:00.5+09:00",
        ).forEach { text ->
            assertThat(codeOf { service.create(requester, body(firstProposedAt = text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-03")
        }
    }

    @Test
    fun `지났거나 지금과 같은 일시는 400 이다`() {
        // 2026-12-28 은 월요일이라 가능한 시간 안이지만 이미 지났다.
        assertThat(codeOf { service.create(requester, body(firstProposedAt = "2026-12-28T19:00:00+09:00")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-400-05")
        // 현재 시각과 정확히 같은 일시도 받지 않는다.
        fixture.clock.now = Instant.parse("2027-01-04T10:00:00Z")
        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-400-05")
        // 1초 전이면 받는다.
        fixture.clock.now = Instant.parse("2027-01-04T09:59:59Z")
        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `상대의 그 요일 가능한 시간을 벗어난 일시는 409 이다`() {
        listOf(
            // 시작 전
            "2027-01-04T18:30:00+09:00",
            // 끝난 뒤
            "2027-01-04T21:30:00+09:00",
            // 다른 요일(화요일)
            "2027-01-05T19:00:00+09:00",
            // 오프셋을 바꿔 KST 로는 화요일 09:00 이 되는 값
            "2027-01-04T19:00:00-05:00",
        ).forEach { text ->
            assertThat(codeOf { service.create(requester, body(firstProposedAt = text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-409-05")
            assertThat(codeOf { service.create(requester, body(secondProposedAt = text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-409-05")
        }
        assertThat(fixture.requests.all()).isEmpty()
    }

    @Test
    fun `가능한 시간의 시작과 끝 시각은 모두 받는다`() {
        // 소요 시간과 마지막 신청 가능 시각이 정해지지 않아 끝 시각(21:00)까지 넉넉하게 받는다.
        service.create(
            requester,
            body(firstProposedAt = "2027-01-04T19:00:00+09:00", secondProposedAt = "2027-01-04T21:00:00+09:00"),
        )

        assertThat(fixture.requests.all()).hasSize(1)
    }

    @Test
    fun `24시에 끝나는 줄이라도 다음 날 0시 시작은 다음 날 요일의 줄로만 판단한다`() {
        val sundayNight = CoffeeChatAvailableTime.of(setOf(DayOfWeek.SUNDAY), 23 * 60, 24 * 60, null)
        val nightOwl = fixture.deeper(3, availableTimes = listOf(sundayNight))
        val request = { second: String ->
            body(receiverMemberId = nightOwl.value, firstProposedAt = "2027-01-03T23:00:00+09:00", secondProposedAt = second)
        }

        // 일요일 23:00 ~ 24:00 줄: 그 줄의 끝과 같은 순간인 월요일 00:00 은 월요일 줄이 없으므로 받지 않는다.
        assertThat(codeOf { service.create(requester, request("2027-01-04T00:00:00+09:00")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-05")
        assertThat(codeOf { service.create(requester, request("2027-01-04T00:30:00+09:00")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-05")
        assertThat(fixture.requests.all()).isEmpty()

        // 월요일에 00:00 부터 시작하는 줄이 있으면 그 줄로 받는다.
        fixture.deepers.setting(
            nightOwl,
            CoffeeChatRequestTestFixture.COHORT,
            open = true,
            availableTimes = listOf(sundayNight, CoffeeChatAvailableTime.of(setOf(DayOfWeek.MONDAY), 0, 60, null)),
        )
        assertThat(service.create(requester, request("2027-01-04T00:00:00+09:00")).created).isTrue()
    }

    @Test
    fun `오픈채팅 링크는 https open kakao com 주소만 받는다`() {
        listOf(
            "https://evil.example/o/sAbCdEfg",
            "https://sub.open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com.evil.com/o/sAbCdEfg",
            "https://open.kakao.com.evil.com",
            "https://user@open.kakao.com/o/sAbCdEfg",
            "https://user:pw@open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com@evil.com/o/sAbCdEfg",
            "https://open.kakao.com\\@evil.com/o/sAbCdEfg",
            "http://open.kakao.com/o/sAbCdEfg",
            "//open.kakao.com/o/sAbCdEfg",
            "https:/open.kakao.com/o/sAbCdEfg",
            "javascript:alert(1)//open.kakao.com/o/sAbCdEfg",
            "intent://open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com:443/o/sAbCdEfg",
            "https://open.kakao.com:8443/o/sAbCdEfg",
            "https://OPEN.KAKAO.COM/o/sAbCdEfg",
            "https://Open.Kakao.com/o/sAbCdEfg",
            "HTTPS://open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com./o/sAbCdEfg",
            " https://open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com/o/sAbCdEfg ",
            "https://open.kakao.com/o/sAb CdEfg",
            "https://open.kakao.com/o/sAbCdEfg\n",
            "https://open.kakao.com/o/sAbCdEfg\r\nhttps://evil.example",
            "https://open.kakao.com/o/sAbCdEfg\t",
            "https://open.kakao.com/o/sAbCdEfg\u0000",
            "https://open.kakao.com/o/sAbCdEfg\u200B",
            "https://open.kakao.com/o/오픈채팅",
            "https://ореn.kakao.com/o/sAbCdEfg",
            "https://open。kakao.com/o/sAbCdEfg",
            "https://open.kakao.com/o/sAbCdEfg#@evil.example",
            "https://open.kakao.com/%zz",
            "https://open.kakao.com",
            "https://open.kakao.com/",
            "https://open.kakao.com/o/" + "a".repeat(231),
            "",
        ).forEach { url ->
            assertThat(codeOf { service.create(requester, body(openChatUrl = url)) })
                .describedAs(url)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-08")
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.events).isEmpty()

        listOf(
            "https://open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com/me/dpm_core",
            "https://open.kakao.com/o/" + "a".repeat(230),
        ).forEachIndexed { index, url ->
            val receiver = fixture.deeper(20L + index)
            service.create(requester, body(receiverMemberId = receiver.value, openChatUrl = url))
            assertThat(fixture.requests.all().last().openChatUrl.value).isEqualTo(url)
        }
    }

    @Test
    fun `장소 링크는 http 와 https 주소를 받고 형식이 틀리면 400 이다`() {
        listOf(
            "ftp://map.naver.com/cafe",
            "javascript:alert(1)",
            "intent://map.naver.com/p/search/cafe",
            "//map.naver.com/p/search/cafe",
            "map.naver.com/p/search/cafe",
            "https:/map.naver.com/p/search/cafe",
            // 호스트가 없다
            "https://",
            "https:///cafe",
            "http://:80/cafe",
            "https://?q=cafe",
            "https://./cafe",
            "https://map.naver.com:port/cafe",
            // 사용자 정보
            "https://user@map.naver.com/p/search/cafe",
            "https://user:pw@map.naver.com/p/search/cafe",
            "https://map.naver.com@evil.example/p/search/cafe",
            // 공백과 제어 문자, 보이지 않는 서식 문자
            " https://map.naver.com/p/search/cafe",
            "https://map.naver.com/p/search/cafe ",
            "https://map.naver.com/p/search/ca fe",
            "https://map.naver.com/p/search/cafe\n",
            "https://map.naver.com/p/search/cafe\t",
            "https://map.naver.com/p/search/cafe\u0000",
            "https://map.naver.com/p/search/ca\u00A0fe",
            "https://map.naver.com/p/search/ca\u3000fe",
            "https://map.naver.com/p/search/cafe\u200B",
            "https://map.naver.com/p/search/\u202Eefac",
            // UTF-16 두 칸으로 적히는 서식 문자(U+1BCA0, U+E0001)
            "https://map.naver.com/p/search/cafe\uD82F\uDCA0",
            "https://map.naver.com/p/search/cafe\uDB40\uDC01",
            // 호스트에는 브라우저가 없는 것으로 읽는 글자(이형 선택자 U+FE0F, U+E0100)를 받지 않는다
            "https://map\uFE0F.naver.com/p/search/cafe",
            "https://map\uDB40\uDD00.naver.com/p/search/cafe",
            // 짝이 없는 서로게이트
            "https://map.naver.com/p/search/cafe\uD83D",
            "https://map.naver.com/p/search/\uDE00cafe",
            // 1000자 초과
            "https://map.naver.com/" + "a".repeat(979),
            "https://map.naver.com/" + "가".repeat(979),
            "",
        ).forEach { url ->
            assertThat(codeOf { service.create(requester, body(placeMapUrl = url)) })
                .describedAs(url)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-07")
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.events).isEmpty()

        listOf(
            // 공급자가 준 업체 홈페이지 주소는 http 일 수 있다.
            "http://www.coffeebean.co.kr",
            "http://www.coffeebean.co.kr/store/store_view.asp?seq=1&name=gangnam#map",
            "https://www.instagram.com/cafe",
            "HTTP://Example.com/Cafe",
            "https://example.com:8443/cafe",
            "https://[2001:db8::1]:8443/cafe",
            // 한글 같은 비 ASCII 문자는 경로에도 호스트에도 받는다.
            "https://map.naver.com/p/search/커피빈 강남역점".replace(" ", "%20"),
            "https://커피빈.한국/매장",
            // 이형 선택자는 호스트에서만 막는다. 경로의 이모지(U+2615 U+FE0F)는 받는다.
            "https://map.naver.com/p/search/\u2615\uFE0F",
            // 호스트만 본다. 경로에 오픈채팅 주소와 같은 글자가 있어도 다른 호스트면 받는다.
            "https://example.com/open.kakao.com",
            "https://not-open.kakao.com/cafe",
            // 1000자까지. 이모지처럼 UTF-16 두 칸인 글자도 한 글자로 센다.
            "https://map.naver.com/" + "a".repeat(978),
            "https://map.naver.com/" + "😀".repeat(978),
        ).forEachIndexed { index, url ->
            val receiver = fixture.deeper(20L + index)
            withdrawAll()
            service.create(requester, body(receiverMemberId = receiver.value, placeMapUrl = url))
            assertThat(fixture.requests.all().last().place.mapUrl).isEqualTo(url)
        }
    }

    @Test
    fun `장소 링크의 포트는 생략하거나 1 에서 65535 사이의 숫자여야 한다`() {
        listOf(
            // 콜론만 있고 숫자가 없다
            "https://map.naver.com:/cafe",
            "https://map.naver.com:",
            "http://map.naver.com:?q=cafe",
            "https://[2001:db8::1]:/cafe",
            // 범위 밖
            "https://map.naver.com:0/cafe",
            "https://map.naver.com:00000/cafe",
            "https://map.naver.com:65536/cafe",
            "https://map.naver.com:99999/cafe",
            "https://map.naver.com:123456/cafe",
            "https://[2001:db8::1]:0/cafe",
            "https://[2001:db8::1]:65536/cafe",
            // 숫자가 아니다
            "https://map.naver.com:80a/cafe",
            "https://map.naver.com:-1/cafe",
            "https://map.naver.com:+80/cafe",
            "https://map.naver.com:８０/cafe",
            "https://map.naver.com:80:80/cafe",
        ).forEach { url ->
            assertThat(codeOf { service.create(requester, body(placeMapUrl = url)) })
                .describedAs(url)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-07")
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.events).isEmpty()

        listOf(
            "https://map.naver.com/cafe",
            "https://map.naver.com",
            "https://map.naver.com:1/cafe",
            "https://map.naver.com:443/cafe",
            "https://map.naver.com:65535/cafe",
            "http://map.naver.com:08080/cafe",
            "https://[2001:db8::1]/cafe",
            "https://[2001:db8::1]:65535/cafe",
        ).forEachIndexed { index, url ->
            val receiver = fixture.deeper(20L + index)
            withdrawAll()
            service.create(requester, body(receiverMemberId = receiver.value, placeMapUrl = url))
            assertThat(fixture.requests.all().last().place.mapUrl).isEqualTo(url)
        }
    }

    @Test
    fun `장소 링크 자리에는 오픈채팅 주소를 넣을 수 없다`() {
        // 오픈채팅 링크는 확정 뒤에만 보여 주는 값이다. 대기 중에도 보이는 장소 링크로 먼저 드러내지 못하게 한다.
        listOf(
            OPEN_CHAT_URL,
            "http://open.kakao.com/o/sAbCdEfg",
            "https://open.kakao.com",
            "https://open.kakao.com?o=sAbCdEfg",
            "https://open.kakao.com#sAbCdEfg",
            "https://open.kakao.com:443/o/sAbCdEfg",
            "https://OPEN.KAKAO.COM/o/sAbCdEfg",
            "HTTPS://Open.Kakao.Com/o/sAbCdEfg",
            "https://open.kakao.com./o/sAbCdEfg",
            // 브라우저가 같은 호스트로 읽는 변형
            "https://open.kakao.com\\o\\sAbCdEfg",
            "https://open%2Ekakao%2Ecom/o/sAbCdEfg",
            "https://ｏｐｅｎ.kakao.com/o/sAbCdEfg",
            "https://open。kakao。com/o/sAbCdEfg",
            "https://\u1D52pen.kakao.com/o/sAbCdEfg",
            // 서버의 유니코드 표에는 없고 새 표를 쓰는 브라우저는 o 로 읽는 글자(U+1CCE4)
            "https://\uD833\uDCE4pen.kakao.com/o/sAbCdEfg",
            // 브라우저가 없는 것으로 읽는 글자를 끼운 호스트(U+E0100, U+180F, U+034F, U+1BCA0)
            "https://open\uDB40\uDD00.kakao.com/o/sAbCdEfg",
            "https://open\u180F.kakao.com/o/sAbCdEfg",
            "https://op\u034Fen.kakao.com/o/sAbCdEfg",
            "https://open\uD82F\uDCA0.kakao.com/o/sAbCdEfg",
        ).forEach { url ->
            assertThat(codeOf { service.create(requester, body(placeMapUrl = url)) })
                .describedAs(url)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-07")
        }
        assertThat(fixture.requests.all()).isEmpty()
    }

    @Test
    fun `장소 이름은 1자에서 100자까지이고 주소는 빈 값부터 255자까지 받는다`() {
        listOf("", "  ", "가".repeat(101), "카페\uD83D", "\uDE00카페").forEach { name ->
            assertThat(codeOf { service.create(requester, body(placeName = name)) })
                .describedAs("name length=${name.length}")
                .isEqualTo("COFFEE_CHAT_REQUEST-400-06")
        }
        listOf("가".repeat(256), "서울\uD83D", "\uDE00서울").forEach { address ->
            assertThat(codeOf { service.create(requester, body(placeAddress = address)) })
                .describedAs("address length=${address.length}")
                .isEqualTo("COFFEE_CHAT_REQUEST-400-06")
        }
        assertThat(fixture.requests.all()).isEmpty()

        // 주소가 없는 장소는 빈 문자열로 온다.
        listOf("가".repeat(100) to "나".repeat(255), "😀".repeat(100) to "", "카페" to " ").forEachIndexed { index, (name, address) ->
            val receiver = fixture.deeper(20L + index)
            withdrawAll()
            service.create(requester, body(receiverMemberId = receiver.value, placeName = name, placeAddress = address))
            assertThat(fixture.requests.all().last().place.name).isEqualTo(name)
            assertThat(fixture.requests.all().last().place.address).isEqualTo(address)
        }
    }

    @Test
    fun `장소 검색 결과의 값을 그대로 보내면 신청할 수 있다`() {
        // 장소 검색(NaverPlaceSearchAdapter)이 돌려주는 세 가지 형태: 공급자의 http 링크, 링크가 없을 때 상호를
        // URL 인코딩해 만든 지도 검색 주소, 주소가 빈 장소.
        val searchResults =
            listOf(
                Triple("커피빈 강남역점", "서울 강남구 강남대로 396", "http://www.coffeebean.co.kr"),
                Triple(
                    "카페 & 베이커리 #1",
                    "서울 강남구 테헤란로 1",
                    "https://map.naver.com/p/search/" + URLEncoder.encode("카페 & 베이커리 #1", Charsets.UTF_8),
                ),
                Triple("이름만 있는 장소", "", "https://map.naver.com/p/search/" + URLEncoder.encode("이름만 있는 장소", Charsets.UTF_8)),
            )

        searchResults.forEachIndexed { index, (name, address, mapUrl) ->
            val receiver = fixture.deeper(20L + index)
            val response =
                service.create(
                    requester,
                    body(receiverMemberId = receiver.value, placeName = name, placeAddress = address, placeMapUrl = mapUrl),
                ).response

            assertThat(response.place.name).isEqualTo(name)
            assertThat(response.place.address).isEqualTo(address)
            assertThat(response.place.naverMapUrl).isEqualTo(mapUrl)
        }
        assertThat(fixture.requests.all()).hasSize(3)
    }

    @Test
    fun `필수 값이 비어 있으면 GLOBAL-400-01 이다`() {
        listOf(
            body(receiverMemberId = null),
            body(receiverMemberId = 0),
            body(receiverMemberId = -1),
            body(story = null),
            body(firstProposedAt = null),
            body(secondProposedAt = null),
            body(placeName = null),
            body(placeAddress = null),
            body(placeMapUrl = null),
            body(openChatUrl = null),
            body().copy(place = null),
        ).forEach { request ->
            assertThat(codeOf { service.create(requester, request) }).isEqualTo("GLOBAL-400-01")
        }
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `본인에게는 신청할 수 없다`() {
        assertThat(codeOf { service.create(requester, body(receiverMemberId = 1)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-400-10")
        // 같은 회원 행은 한 번만 잠근다.
        assertThat(fixture.events.filter { it.startsWith("lock:") }).containsExactly("lock:1")
    }

    @Test
    fun `상대가 현재 기수 활동 회원이 아니면 404 이고 없는 회원도 같은 코드다`() {
        val suspended = fixture.deeper(3)
        fixture.deepers.loseEligibility(suspended)
        val withdrawn = fixture.memberRow(4, status = MemberStatus.WITHDRAWN)

        listOf(suspended.value, withdrawn.value, 999L).forEach { receiverId ->
            assertThat(codeOf { service.create(requester, body(receiverMemberId = receiverId)) })
                .describedAs("receiver=$receiverId")
                .isEqualTo("COFFEE_CHAT_REQUEST-404-01")
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    @Test
    fun `상대가 닫아 두었거나 설정을 저장한 적이 없으면 409 이다`() {
        val closed = fixture.deeper(3, open = false)
        val neverSaved = fixture.deeper(4, open = null)

        listOf(closed, neverSaved).forEach { receiver ->
            assertThat(codeOf { service.create(requester, body(receiverMemberId = receiver.value)) })
                .isEqualTo("COFFEE_CHAT_REQUEST-409-01")
        }
    }

    @Test
    fun `신청자가 현재 기수 활동 회원이 아니거나 회원 행이 없으면 MEMBER-404-04 다`() {
        val suspended = fixture.deeper(3)
        fixture.deepers.loseEligibility(suspended)
        val softDeleted = fixture.memberRow(4, deletedAt = NOW)
        val withdrawn = fixture.memberRow(5, status = MemberStatus.WITHDRAWN)

        listOf(suspended, softDeleted, withdrawn, MemberId(999)).forEach { memberId ->
            assertThat(codeOf { service.create(memberId, body()) })
                .describedAs("requester=$memberId")
                .isEqualTo("MEMBER-404-04")
        }
        assertThat(fixture.requests.all()).isEmpty()
    }

    @Test
    fun `명함을 등록하지 않은 신청자는 409-15 이고 명함 화면과 같은 사유이며 등록하면 신청할 수 있다`() {
        val noCard = fixture.deeper(3, card = false)
        val card = { fixture.deepers.queryService.getDeeperCard(noCard, target).requestEligibility }

        assertThat(card().blockReason).isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
        assertThat(codeOf { service.create(noCard, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-15")
        // 신청자 쪽 사유가 상대 쪽 사유보다 먼저다. 상대가 닫았거나 자격이 없어도 같은 코드다.
        val closed = fixture.deeper(4, open = false)
        assertThat(codeOf { service.create(noCard, body(receiverMemberId = closed.value)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-15")
        fixture.memberRow(5)
        assertThat(codeOf { service.create(noCard, body(receiverMemberId = 5)) }).isEqualTo("COFFEE_CHAT_REQUEST-409-15")
        // 본인에게 보내는 요청은 명함보다 먼저 걸린다.
        assertThat(codeOf { service.create(noCard, body(receiverMemberId = noCard.value)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-400-10")
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()

        fixture.deepers.registerCard(noCard)

        assertThat(card().requestable).isTrue()
        assertThat(service.create(noCard, body()).created).isTrue()
    }

    @Test
    fun `명함을 등록하지 않은 상대는 열어 두었어도 404-01 이고 등록하면 신청할 수 있다`() {
        // 명함 없이 열 수 없게 되기 전에 만들어진 설정 행: 열림, 가능한 시간 있음, 명함 없음.
        val noCard = fixture.deeper(3, card = false)

        assertThat(fixture.deepers.eligibilityChecker.check(requester, noCard).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        assertThat(codeOf { service.create(requester, body(receiverMemberId = noCard.value)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-01")
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()

        fixture.deepers.registerCard(noCard)

        assertThat(service.create(requester, body(receiverMemberId = noCard.value)).created).isTrue()
    }

    @Test
    fun `활성 기수가 없으면 COHORT-404-1 이고 번호가 가장 큰 이전 기수로 신청을 만들지 않는다`() {
        // 기수 행과 두 회원의 그 기수 활동 자격·명함·열린 설정은 그대로 남아 있고 활성 기수만 없다.
        fixture.deepers.deactivateAllCohorts()

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COHORT-404-1")
        assertThat(codeOf { service.create(requester, body(requestKey = REQUEST_KEY)) }).isEqualTo("COHORT-404-1")

        // 대체가 있는 조회(cohort-fallback)는 한 번도 부르지 않는다.
        assertThat(fixture.deepers.cohortQueries).containsExactly("cohort", "cohort")
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    @Test
    fun `새 신청은 활성 기수를 대체 없이 한 번만 읽어 판정과 가능한 시간 조회와 저장에 같이 쓴다`() {
        service.create(requester, body())

        assertThat(fixture.deepers.cohortQueries).containsExactly("cohort")
        assertThat(fixture.requests.all().single().cohortId).isEqualTo(CoffeeChatRequestTestFixture.COHORT)
    }

    @Test
    fun `같은 요청 키의 재전송은 활성 기수가 없어졌거나 상대가 닫은 뒤에도 활성 기수를 읽지 않고 처음 신청을 돌려준다`() {
        val first = service.create(requester, body(requestKey = REQUEST_KEY))
        fixture.deepers.setting(target, CoffeeChatRequestTestFixture.COHORT, open = false)
        fixture.deepers.deactivateAllCohorts()
        fixture.deepers.cohortQueries.clear()

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(first.response)
        assertThat(fixture.deepers.cohortQueries).isEmpty()
        assertThat(fixture.requests.all()).hasSize(1)
        // 같은 키라도 내용이 다르면 활성 기수와 무관하게 409-06 이고, 키 없이 보낸 새 신청은 COHORT-404-1 이다.
        assertThat(codeOf { service.create(requester, body(requestKey = REQUEST_KEY, story = "다른 이야기")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-06")
        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COHORT-404-1")
    }

    @Test
    fun `후보 일시가 신청자나 상대의 확정된 약속과 시작 시각이 같으면 409-16 이고 아무것도 만들지 않는다`() {
        (4L..5L).forEach { fixture.deeper(it) }
        // 신청자(1)와 상대(2)가 각각 다른 신청의 신청자·받은 회원으로 확정해 둔 경우.
        val others = listOf(1L to 4L, 4L to 1L, 2L to 5L, 5L to 2L)
        // 첫째 후보와 겹치는 경우와, 두 후보 중 둘째 후보만 겹치는 경우.
        val confirmedAts =
            listOf(CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT, CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT)

        others.forEach { (otherRequester, otherReceiver) ->
            confirmedAts.forEach { confirmedAt ->
                val other =
                    fixture.existingRequest(
                        requesterId = otherRequester,
                        receiverId = otherReceiver,
                        status = CoffeeChatRequestStatus.CONFIRMED,
                        confirmedStartAt = confirmedAt,
                    )

                assertThat(codeOf { service.create(requester, body(requestKey = REQUEST_KEY)) })
                    .describedAs("$otherRequester -> $otherReceiver, $confirmedAt")
                    .isEqualTo("COFFEE_CHAT_REQUEST-409-16")

                fixture.requests.delete(other.requireId())
            }
        }
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()

        // 충돌하던 약속이 없어지면 같은 요청 키로 그대로 만들어진다.
        assertThat(service.create(requester, body(requestKey = REQUEST_KEY)).created).isTrue()
    }

    @Test
    fun `확정된 약속과의 충돌은 두 사람을 함께 넣어 후보마다 충돌 규칙이 정한 범위로만 읽는다`() {
        service.create(requester, body())

        assertThat(fixture.requests.conflictQueries.map { Triple(it.memberIds, it.from, it.to) })
            .containsExactly(
                Triple(
                    setOf(requester, target),
                    CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT,
                    CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT,
                ),
                Triple(
                    setOf(requester, target),
                    CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT,
                    CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT,
                ),
            )
        // 두 회원 행을 잠근 뒤, 저장하기 전에 읽는다.
        val conflictQueryAt = fixture.events.indexOf("conflicts:1,2")
        assertThat(conflictQueryAt).isGreaterThan(fixture.events.indexOf("lock:2"))
        assertThat(conflictQueryAt).isLessThan(fixture.events.indexOf("save:1->2"))
    }

    @Test
    fun `확정되지 않은 신청의 후보 일시와 시작 시각이 다른 확정 약속과 두 사람과 무관한 확정 약속은 신청을 막지 않는다`() {
        (4L..9L).forEach { fixture.deeper(it) }
        // 같은 후보 일시(월요일 19:00, 20:00)를 가진 대기·거절·철회·만료 신청. 확정된 약속이 아니다.
        fixture.existingRequest(requesterId = 4, receiverId = 2)
        fixture.existingRequest(requesterId = 5, receiverId = 2, status = CoffeeChatRequestStatus.REJECTED)
        fixture.existingRequest(requesterId = 6, receiverId = 1, status = CoffeeChatRequestStatus.WITHDRAWN)
        fixture.existingRequest(requesterId = 7, receiverId = 1, status = CoffeeChatRequestStatus.EXPIRED)
        // 신청자와 상대의 확정 약속이지만 시작 시각이 다르다(30분 뒤). 약속 길이는 정해지지 않아 시작 시각이 같을 때만 겹침이다.
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 8,
            status = CoffeeChatRequestStatus.CONFIRMED,
            confirmedStartAt = CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT.plusSeconds(1800),
        )
        fixture.existingRequest(
            requesterId = 9,
            receiverId = 2,
            status = CoffeeChatRequestStatus.CONFIRMED,
            confirmedStartAt = CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT.plusSeconds(1800),
        )
        // 같은 시작 시각이지만 두 사람과 무관한 확정 약속.
        fixture.existingRequest(requesterId = 8, receiverId = 9, status = CoffeeChatRequestStatus.CONFIRMED)

        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `이미 거절되던 신청은 확정된 약속과 겹쳐도 기존 오류 코드 그대로다`() {
        val closed = fixture.deeper(4, open = false)
        fixture.deeper(5)
        fixture.existingRequest(requesterId = 1, receiverId = 5, status = CoffeeChatRequestStatus.CONFIRMED)

        assertThat(codeOf { service.create(requester, body(receiverMemberId = closed.value)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-01")
        // 첫 후보(월요일 19:00)는 확정된 약속과 겹치고 둘째 후보(화요일)는 상대의 가능한 시간 밖이다.
        assertThat(codeOf { service.create(requester, body(secondProposedAt = "2027-01-05T19:00:00+09:00")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-05")
        // 같은 요청 키의 재전송은 그 뒤에 충돌하는 약속이 생겨도 처음 신청을 돌려준다.
        fixture.requests.all().forEach { fixture.requests.delete(it.requireId()) }
        val first = service.create(requester, body(requestKey = REQUEST_KEY))
        fixture.existingRequest(requesterId = 1, receiverId = 5, status = CoffeeChatRequestStatus.CONFIRMED)
        assertThat(service.create(requester, body(requestKey = REQUEST_KEY)).response).isEqualTo(first.response)
    }

    @Test
    fun `자신이 커피챗을 닫아 두어도 다른 사람에게 신청할 수 있다`() {
        val closedRequester = fixture.deeper(3, open = false)

        assertThat(service.create(closedRequester, body()).created).isTrue()
    }

    @Test
    fun `응답을 기다리는 보낸 신청은 3건까지다`() {
        (3L..5L).forEach { fixture.deeper(it) }
        (3L..5L).forEach { service.create(requester, body(receiverMemberId = it)) }

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-02")
        assertThat(fixture.requests.all()).hasSize(3)

        // 한 건이 대기에서 벗어나면 다시 보낼 수 있다.
        val first = fixture.requests.all().first()
        fixture.requests.changeStatus(first.requireId(), CoffeeChatRequestStatus.CONFIRMED, NOW)
        // 그 신청은 첫 후보(19:00)로 확정됐으므로 겹치지 않는 일시로 보낸다.
        val apart = body(firstProposedAt = "2027-01-04T19:30:00+09:00", secondProposedAt = "2027-01-04T20:30:00+09:00")
        assertThat(service.create(requester, apart).created).isTrue()
        // 다른 회원의 한도에는 영향을 주지 않는다. 회원 3 은 19:00 약속이 있어 약속이 없는 회원에게 보낸다.
        assertThat(service.create(target, body(receiverMemberId = 4)).created).isTrue()
    }

    @Test
    fun `받은 신청은 보낸 대기 한도에 들어가지 않는다`() {
        (3L..5L).forEach {
            fixture.deeper(it)
            fixture.existingRequest(requesterId = it, receiverId = 1)
        }

        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `같은 상대에게 보낸 신청이 대기 중이면 다시 보낼 수 없다`() {
        service.create(requester, body())

        assertThat(codeOf { service.create(requester, body(story = "다른 이야기")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-03")
        assertThat(fixture.requests.all()).hasSize(1)
    }

    @Test
    fun `상대가 나에게 보낸 신청이 대기 중이어도 내가 그 상대에게 신청할 수 있다`() {
        // 교차 신청을 막을지는 기획에서 정해지지 않았다. 지금은 보낸 방향만 본다.
        fixture.existingRequest(requesterId = 2, receiverId = 1)

        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `거절된 뒤 7일 동안은 같은 상대에게 다시 신청할 수 없고 7일이 되는 순간부터 가능하다`() {
        val rejectedAt = NOW.minus(Duration.ofDays(3))
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.REJECTED,
            requestedAt = rejectedAt.minusSeconds(3600),
            statusChangedAt = rejectedAt,
        )
        val reapplyAvailableAt = rejectedAt.plus(Duration.ofDays(7))

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        // 경계 직전
        fixture.clock.now = reapplyAvailableAt.minusNanos(1_000)
        assertThat(codeOf { service.create(requester, body(firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        // 다른 상대에게는 그 사이에도 신청할 수 있다.
        fixture.deeper(3)
        assertThat(
            service.create(
                requester,
                body(receiverMemberId = 3, firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00"),
            ).created,
        ).isTrue()
        // 정확히 7일이 된 순간부터 가능하다.
        fixture.clock.now = reapplyAvailableAt
        assertThat(
            service.create(
                requester,
                body(firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00"),
            ).created,
        ).isTrue()
    }

    @Test
    fun `만료된 신청의 재신청 제한은 응답 기한부터 7일이다`() {
        val dueAt = NOW.minus(Duration.ofDays(2))
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.EXPIRED,
            requestedAt = dueAt.minus(Duration.ofDays(7)),
            // 배치가 하루 늦게 상태를 바꿨어도 제한은 응답 기한부터 센다.
            statusChangedAt = dueAt.plus(Duration.ofDays(1)),
            responseDueAt = dueAt,
        )

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        assertThat(fixture.deepers.eligibilityChecker.check(requester, target).reapplyAvailableAt)
            .isEqualTo(dueAt.plus(Duration.ofDays(7)))
    }

    @Test
    fun `응답 기한이 지난 대기 신청은 만료로 보아 한도에서 빠지고 재신청 제한이 걸린다`() {
        (3L..5L).forEach { fixture.deeper(it) }
        val dueAt = NOW.minusSeconds(1)
        // 상태를 바꾸는 배치가 아직 돌지 않아 저장된 상태는 대기다.
        (2L..4L).forEach {
            fixture.existingRequest(
                requesterId = 1,
                receiverId = it,
                requestedAt = dueAt.minus(Duration.ofDays(7)),
                responseDueAt = dueAt,
            )
        }

        // 대기 3건이 모두 기한이 지났으므로 새 상대에게 보낼 수 있다.
        assertThat(service.create(requester, body(receiverMemberId = 5)).created).isTrue()
        // 기한이 지난 상대에게는 "대기 중"이 아니라 재신청 제한으로 막힌다.
        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        // 응답 기한이 정확히 지금인 신청도 만료다.
        fixture.deeper(6)
        fixture.existingRequest(requesterId = 1, receiverId = 6, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = NOW)
        assertThat(codeOf { service.create(requester, body(receiverMemberId = 6)) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
    }

    @Test
    fun `확정된 신청은 재신청 제한과 대기 한도에 들어가지 않는다`() {
        // 확정된 약속의 시작 시각은 새 후보 일시와 다르다. 같은 시작 시각이면 이력 제한이 아니라 일정 충돌(409-16)로 막힌다.
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.CONFIRMED,
            confirmedStartAt = CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT.minus(Duration.ofDays(7)),
        )

        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `이전 기수에 보낸 신청도 대기 한도와 같은 상대 대기에 들어간다`() {
        val previous = CoffeeChatRequestTestFixture.PREVIOUS_COHORT
        (3L..6L).forEach { fixture.deeper(it) }
        // 이전 기수에 보낸 신청 2건이 아직 응답을 기다린다.
        fixture.existingRequest(requesterId = 1, receiverId = 2, cohortId = previous)
        fixture.existingRequest(requesterId = 1, receiverId = 3, cohortId = previous)

        // 같은 상대에게는 기수가 바뀌어도 다시 보낼 수 없다.
        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-03")
        // 이번 기수에 한 건을 더 보내면 3건이 되어 한도에 걸린다.
        assertThat(service.create(requester, body(receiverMemberId = 4)).created).isTrue()
        assertThat(fixture.requests.all().last().cohortId).isEqualTo(CohortId(19))
        assertThat(codeOf { service.create(requester, body(receiverMemberId = 5)) }).isEqualTo("COFFEE_CHAT_REQUEST-409-02")
        assertThat(fixture.requests.all()).hasSize(3)
    }

    @Test
    fun `이전 기수에 보낸 신청이 거절되거나 만료된 지 7일이 안 됐으면 재신청 제한이 걸린다`() {
        val previous = CoffeeChatRequestTestFixture.PREVIOUS_COHORT
        fixture.deeper(3)
        fixture.deeper(4)
        val rejectedAt = NOW.minus(Duration.ofDays(6))
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.REJECTED,
            requestedAt = rejectedAt.minusSeconds(3600),
            statusChangedAt = rejectedAt,
            cohortId = previous,
        )
        val dueAt = NOW.minus(Duration.ofDays(1))
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 3,
            status = CoffeeChatRequestStatus.EXPIRED,
            requestedAt = dueAt.minus(Duration.ofDays(7)),
            statusChangedAt = dueAt,
            responseDueAt = dueAt,
            cohortId = previous,
        )
        // 7일이 지난 이전 기수의 거절은 제한에 들어가지 않는다.
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 4,
            status = CoffeeChatRequestStatus.REJECTED,
            requestedAt = NOW.minus(Duration.ofDays(30)),
            statusChangedAt = NOW.minus(Duration.ofDays(7)),
            cohortId = previous,
        )

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        assertThat(fixture.deepers.eligibilityChecker.check(requester, target).reapplyAvailableAt)
            .isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        assertThat(codeOf { service.create(requester, body(receiverMemberId = 3)) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")
        assertThat(service.create(requester, body(receiverMemberId = 4)).created).isTrue()
    }

    @Test
    fun `이력 조회와 판정은 같은 시각을 쓰고 판정에 쓰이지 않는 오래된 신청은 읽지 않는다`() {
        fixture.deeper(3)
        // 판정에 쓰이는 것: 기한이 남은 대기(다른 상대 포함), 이 상대의 7일 이내 거절.
        fixture.existingRequest(requesterId = 1, receiverId = 3)
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.REJECTED,
            statusChangedAt = NOW.minus(Duration.ofDays(7)).plusNanos(1_000),
        )
        // 쓰이지 않는 것: 이 상대의 7일 지난 거절·만료, 다른 상대의 거절·기한 지난 대기, 확정.
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.REJECTED,
            statusChangedAt = NOW.minus(Duration.ofDays(7)),
        )
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.EXPIRED,
            requestedAt = NOW.minus(Duration.ofDays(20)),
            responseDueAt = NOW.minus(Duration.ofDays(13)),
        )
        fixture.existingRequest(requesterId = 1, receiverId = 3, status = CoffeeChatRequestStatus.REJECTED)
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 3,
            requestedAt = NOW.minus(Duration.ofDays(8)),
            responseDueAt = NOW.minus(Duration.ofDays(1)),
        )
        fixture.existingRequest(requesterId = 1, receiverId = 2, status = CoffeeChatRequestStatus.CONFIRMED)
        // 시계가 마이크로초 아래 값을 가져도 조회와 판정에는 마이크로초로 맞춘 같은 시각이 간다.
        fixture.clock.now = NOW.plusNanos(999)

        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-04")

        val query = fixture.requests.historyQueries.single()
        assertThat(query.now).isEqualTo(NOW)
        assertThat(query.reapplyWait).isEqualTo(Duration.ofDays(7))
        assertThat(query.result.map { it.receiverId.value to it.status })
            .containsExactlyInAnyOrder(3L to CoffeeChatRequestStatus.PENDING, 2L to CoffeeChatRequestStatus.REJECTED)
    }

    @Test
    fun `같은 요청 키와 같은 내용으로 다시 보내면 새로 만들지 않고 처음 신청을 돌려준다`() {
        val first = service.create(requester, body(requestKey = REQUEST_KEY))

        // 대소문자만 다른 키도 같은 키다.
        val replayed = service.create(requester, body(requestKey = REQUEST_KEY.uppercase()))

        assertThat(first.created).isTrue()
        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(first.response)
        assertThat(fixture.requests.all()).hasSize(1)
        assertThat(fixture.requests.all().single().requestKey!!.value).isEqualTo(REQUEST_KEY)
        // 알림도 다시 만들지 않는다.
        assertThat(fixture.inbox.all()).hasSize(2)
    }

    @Test
    fun `재전송은 신청의 상태가 바뀌었거나 일시가 지난 뒤에도 같은 신청을 돌려준다`() {
        val first = service.create(requester, body(requestKey = REQUEST_KEY))
        val id = fixture.requests.all().single().requireId()
        (3L..5L).forEach {
            fixture.deeper(it)
            fixture.existingRequest(requesterId = 1, receiverId = it)
        }

        listOf(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestStatus.EXPIRED, CoffeeChatRequestStatus.CONFIRMED)
            .forEach { status ->
                fixture.requests.changeStatus(id, status, NOW.plusSeconds(60))
                // 후보 일시가 모두 지났고, 상대가 닫았고, 보낸 대기가 3건이어도 재전송은 처음 결과를 돌려준다.
                fixture.clock.now = Instant.parse("2027-02-01T00:00:00Z")
                fixture.deepers.setting(target, CoffeeChatRequestTestFixture.COHORT, open = false)

                val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

                assertThat(replayed.created).isFalse()
                assertThat(replayed.response.requestId).isEqualTo(first.response.requestId)
                assertThat(replayed.response.status).isEqualTo(status)
                assertThat(replayed.response.copy(status = CoffeeChatRequestStatus.PENDING)).isEqualTo(first.response)
            }
        assertThat(fixture.requests.all()).hasSize(4)
    }

    @Test
    fun `응답 기한이 지난 대기 신청을 재전송하면 응답의 상태는 만료다`() {
        val first = service.create(requester, body(requestKey = REQUEST_KEY))
        val dueAt = first.response.responseDueAt

        fixture.clock.now = dueAt.minusMillis(1)
        assertThat(service.create(requester, body(requestKey = REQUEST_KEY)).response.status)
            .isEqualTo(CoffeeChatRequestStatus.PENDING)

        // 이력 판정과 같은 경계다. 기한 시각부터 만료로 본다.
        listOf(dueAt, dueAt.plusSeconds(1)).forEach { now ->
            fixture.clock.now = now
            val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

            assertThat(replayed.created).isFalse()
            assertThat(replayed.response.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
            assertThat(replayed.response.copy(status = CoffeeChatRequestStatus.PENDING)).isEqualTo(first.response)
        }
        // 저장된 상태를 바꾸지는 않는다.
        assertThat(fixture.requests.all().single().status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `같은 요청 키인데 내용이 하나라도 다르면 409 이다`() {
        fixture.deeper(3)
        service.create(requester, body(requestKey = REQUEST_KEY))

        listOf(
            body(requestKey = REQUEST_KEY, receiverMemberId = 3),
            body(requestKey = REQUEST_KEY, story = "$STORY!"),
            body(requestKey = REQUEST_KEY, firstProposedAt = "2027-01-04T19:30:00+09:00"),
            body(requestKey = REQUEST_KEY, secondProposedAt = "2027-01-04T20:30:00+09:00"),
            // 두 일시의 순서만 바꿔도 다른 내용이다.
            body(requestKey = REQUEST_KEY, firstProposedAt = MONDAY_20, secondProposedAt = MONDAY_19),
            body(requestKey = REQUEST_KEY, placeName = "다른 카페"),
            body(requestKey = REQUEST_KEY, placeAddress = "다른 주소"),
            body(requestKey = REQUEST_KEY, placeMapUrl = "https://naver.me/other"),
            body(requestKey = REQUEST_KEY, openChatUrl = "https://open.kakao.com/o/other"),
        ).forEach { request ->
            assertThat(codeOf { service.create(requester, request) }).isEqualTo("COFFEE_CHAT_REQUEST-409-06")
        }
        assertThat(fixture.requests.all()).hasSize(1)
        assertThat(fixture.inbox.all()).hasSize(2)
    }

    @Test
    fun `같은 요청 키로 없는 상대를 적어 보내면 404 가 아니라 409 이다`() {
        service.create(requester, body(requestKey = REQUEST_KEY))
        val notEligible = fixture.memberRow(8)
        val eventsBefore = fixture.events.size

        // 회원 행이 없는 상대, 자격이 없는 상대 모두 요청 키 판단이 먼저다.
        assertThat(codeOf { service.create(requester, body(requestKey = REQUEST_KEY, receiverMemberId = 999)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-06")
        assertThat(codeOf { service.create(requester, body(requestKey = REQUEST_KEY, receiverMemberId = notEligible.value)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-06")
        // 두 회원 행은 그대로 ID 오름차순으로 잠근 뒤에 판단한다.
        assertThat(fixture.events.drop(eventsBefore))
            .containsExactly("lock:1", "lock:999", "findByKey:1", "lock:1", "lock:8", "findByKey:1")

        // 그 키로 만든 신청이 없으면 없는 상대는 그대로 404 다.
        assertThat(codeOf { service.create(target, body(requestKey = REQUEST_KEY, receiverMemberId = 999)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-01")
        assertThat(codeOf { service.create(requester, body(receiverMemberId = 999)) }).isEqualTo("COFFEE_CHAT_REQUEST-404-01")
        assertThat(fixture.requests.all()).hasSize(1)
    }

    @Test
    fun `재전송 응답의 상대 이름과 파트는 지금의 프로필이다`() {
        val first = service.create(requester, body(requestKey = REQUEST_KEY)).response
        // 신청 뒤에 상대의 파트가 바뀌었다. 신청에는 상대의 이름·파트를 따로 남기지 않는다.
        fixture.memberRow(2, part = MemberPart.DESIGN)

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY)).response

        assertThat(first.receiver.part).isEqualTo(MemberPart.SERVER)
        assertThat(replayed.receiver.part).isEqualTo(MemberPart.DESIGN)
        assertThat(replayed.copy(receiver = first.receiver)).isEqualTo(first)
    }

    @Test
    fun `요청 키는 신청자마다 따로이고 다른 키로 보내도 대기 제한은 그대로다`() {
        // 다른 회원이 같은 키를 써도 서로의 신청과 섞이지 않는다.
        service.create(requester, body(requestKey = REQUEST_KEY))
        assertThat(service.create(target, body(receiverMemberId = 1, requestKey = REQUEST_KEY)).created).isTrue()

        // 같은 상대에게 다른 키로 다시 보내면 재전송이 아니라 새 신청이므로 중복 제한에 걸린다.
        assertThat(codeOf { service.create(requester, body(requestKey = "00000000-0000-4000-8000-000000000001")) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-03")
        // 키 없이 보내도 마찬가지다.
        assertThat(codeOf { service.create(requester, body()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-03")
        assertThat(fixture.requests.all()).hasSize(2)
    }

    @Test
    fun `요청 키는 UUID 형식만 받는다`() {
        listOf(
            "",
            "abc",
            "3f2a7c1e9b4d4e8aa1c25d6e7f8091ab",
            "$REQUEST_KEY ",
            " $REQUEST_KEY",
            "${REQUEST_KEY}0",
            "gf2a7c1e-9b4d-4e8a-a1c2-5d6e7f8091ab",
            "3f2a7c1e-9b4d-4e8a-a1c2-5d6e7f8091a\n",
            "{$REQUEST_KEY}",
        ).forEach { key ->
            assertThat(codeOf { service.create(requester, body(requestKey = key)) })
                .describedAs(key)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-09")
        }
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `신청하면 상대와 신청자의 알림함에 알림이 한 건씩 생긴다`() {
        val response = service.create(requester, body()).response

        val notifications = fixture.inbox.all()
        assertThat(notifications).hasSize(2)
        val received = notifications.single { it.recipientId == target }
        val sent = notifications.single { it.recipientId == requester }
        assertThat(received.type).isEqualTo("REQUEST_RECEIVED")
        assertThat(received.category).isEqualTo(InboxNotificationCategory.RECEIVED)
        assertThat(received.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        assertThat(sent.type).isEqualTo("REQUEST_SENT")
        assertThat(sent.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(sent.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        notifications.forEach {
            assertThat(it.area).isEqualTo(InboxNotificationArea.COFFEE_CHAT)
            assertThat(it.target.type).isEqualTo("COFFEE_CHAT_REQUEST")
            assertThat(it.target.id).isEqualTo(response.requestId)
            assertThat(it.occurredAt).isEqualTo(NOW)
            // OS 푸시는 "신청 도착"에만 붙는다.
            assertThat(it.pushRequested).isEqualTo(it.type == "REQUEST_RECEIVED")
            assertThat(it.readAt).isNull()
        }
    }

    @Test
    fun `알림에는 이야기 원문과 오픈채팅 링크와 장소가 들어가지 않는다`() {
        service.create(requester, body())

        fixture.inbox.all().forEach { notification ->
            val text = listOf(notification.title, notification.body) + notification.payload.keys + notification.payload.values
            assertThat(text).noneMatch { it.contains(STORY) || it.contains("이야기 나누고") }
            assertThat(text).noneMatch { it.contains("open.kakao") || it.contains("http") || it.contains("://") }
            assertThat(text).noneMatch { it.contains(CoffeeChatRequestTestFixture.PLACE_NAME) }
        }
    }

    @Test
    fun `신청이 거절되면 알림도 신청도 남지 않는다`() {
        fixture.deeper(3, open = false)

        listOf(
            body(receiverMemberId = 3),
            body(story = ""),
            body(firstProposedAt = "2027-01-05T19:00:00+09:00"),
            body(receiverMemberId = 1),
        ).forEach { request -> catchThrowable { service.create(requester, request) } }

        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    @Test
    fun `신청한 뒤 명함 화면의 신청 가능 여부가 같은 판정으로 바뀐다`() {
        (3L..4L).forEach { fixture.deeper(it) }
        val card = { targetId: MemberId -> fixture.deepers.queryService.getDeeperCard(requester, targetId).requestEligibility }
        assertThat(card(target).requestable).isTrue()

        service.create(requester, body())

        assertThat(card(target).requestable).isFalse()
        assertThat(card(target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        assertThat(card(target).reapplyAvailableAt).isNull()
        // 다른 상대는 아직 신청할 수 있다.
        assertThat(card(MemberId(3)).requestable).isTrue()

        (3L..4L).forEach { service.create(requester, body(receiverMemberId = it)) }
        val fifth = fixture.deeper(5)
        assertThat(card(fifth).blockReason).isEqualTo(CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED)
        // 이 상대에 대한 사유가 한도보다 먼저 나온다.
        assertThat(card(target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)

        // 상대가 거절하면 재신청 가능 시각이 함께 나온다.
        val rejectedAt = NOW.plusSeconds(3600)
        val toTarget = fixture.requests.all().first { it.receiverId == target }
        fixture.requests.changeStatus(toTarget.requireId(), CoffeeChatRequestStatus.REJECTED, rejectedAt)
        fixture.clock.now = rejectedAt
        assertThat(card(target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(card(target).reapplyAvailableAt).isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        // 대기가 2건으로 줄어 다른 상대에게는 다시 보낼 수 있다.
        assertThat(card(fifth).requestable).isTrue()
        // 상대가 보는 내 명함에는 영향이 없다(보낸 방향만 본다).
        assertThat(fixture.deepers.queryService.getDeeperCard(target, requester).requestEligibility.requestable).isTrue()
    }

    /** 지금까지 만든 신청을 모두 철회로 바꿔 대기 한도와 같은 상대 제한에서 빼 둔다. 확정과 달리 시각을 차지하지 않는다. */
    private fun withdrawAll() {
        fixture.requests.all().forEach {
            fixture.requests.changeStatus(it.requireId(), CoffeeChatRequestStatus.WITHDRAWN, NOW)
        }
    }

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
