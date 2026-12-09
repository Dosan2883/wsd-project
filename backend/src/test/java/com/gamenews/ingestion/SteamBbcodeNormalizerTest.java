package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** 계획의 AI 실행 금지 원칙에 따라 개발자가 직접 실행하는 정규화 회귀 소스다. */
class SteamBbcodeNormalizerTest {
    private final SteamContent content = new SteamContent();

    @Test void BB마커와따옴표및줄바꿈을보존하며두이미지매크로를확장한다() {
        String input = """
            [h2]Update[/h2]
            [b]Bold[/b] [i]Italic[/i] [url="https://example.com/?a=1&b=2"]Details[/url]
            \\[ ANIMATION \\]
            [carousel][img src="{STEAM_CLAN_IMAGE}/123/one.png" alt="기능 [미리보기]"][/img][/carousel]
            [video webm="{STEAM_CLAN_LOC_IMAGE}/123/movie.webm" mp4="{STEAM_CLAN_IMAGE}/123/movie.mp4"][/video]
            [previewyoutube="abcdefghijk;full"][/previewyoutube]
            """;
        String normalized = content.normalizeBbcode(input);
        assertThat(normalized).contains("[h2]Update[/h2]\n", "[b]Bold[/b] [i]Italic[/i]",
            "[url=\"https://example.com/?a=1&b=2\"]Details[/url]", "\\[ ANIMATION \\]",
            "[img src=\"https://clan.fastly.steamstatic.com/images/123/one.png\" alt=\"기능 [미리보기]\"][/img]",
            "webm=\"https://clan.fastly.steamstatic.com/images/123/movie.webm\"",
            "[previewyoutube=\"abcdefghijk;full\"][/previewyoutube]");
        assertThat(normalized).doesNotContain("{STEAM_CLAN_", "\uE000", "\uE001");
    }

    @Test void 구형HTML은안전한서식링크이미지목록과표로변환한다() {
        String normalized = content.normalizeBbcode("""
            <h2>공지</h2><p align="center"><strong>굵게</strong><br><em>강조</em><u>밑줄</u><s>취소</s></p>
            <a href="https://example.com/?a=1&amp;b=2" onclick="bad()">자세히</a>
            <img src="https://clan.fastly.steamstatic.com/images/1/cover.png" alt='설명 "] [img]' onerror="bad()">
            <ol><li>첫째</li><li>둘째</li></ol><blockquote>인용</blockquote>
            <table><tr><th>항목</th><td>값</td></tr></table>
            """);
        assertThat(normalized).contains("[h2]공지[/h2]", "[p align=center][b]굵게[/b]\n[i]강조[/i][u]밑줄[/u][s]취소[/s][/p]",
            "[url=\"https://example.com/?a=1&b=2\"]자세히[/url]", "[olist][li]첫째[/li][li]둘째[/li][/olist]",
            "[quote]인용[/quote]", "[table][tr][th]항목[/th][td]값[/td][/tr][/table]",
            "[img src=\"https://clan.fastly.steamstatic.com/images/1/cover.png\" alt=\"설명 ”] [img]\"][/img]");
        assertThat(normalized).doesNotContain("onclick", "onerror", "<a", "<img", "<h2", "<table");
    }

    @Test void 위험HTML과이벤트속성및허용되지않은HTML미디어주소는출력하지않는다() {
        String normalized = content.normalizeBbcode("""
            &lt;script&gt;encodedAttack()&lt;/script&gt;<script>rawAttack()</script><style>secret</style>
            <iframe src="https://evil.example"></iframe><svg><a onload="bad()">bad</a></svg><math>bad</math>
            <form>bad</form><object>bad</object><embed src="https://evil.example"><noscript>bad</noscript><template>bad</template>
            <a href="javascript:alert(1)">안전한 제목</a><img src="https://evil.example/image.png" onerror="bad()">
            <img src="https://steamstatic.com.evil.example/image.png"><img src="https://user:pass@clan.fastly.steamstatic.com/a.png">
            <p>본문</p>[url="<script>inAttribute()</script>"]라벨[/url]
            [img src="https://clan.fastly.steamstatic.com/a.png" onerror="eventAttack()" alt="onerror=설명"][/img]
            """);
        assertThat(normalized).contains("안전한 제목", "[p]본문[/p]", "라벨", "alt=\"onerror=설명\"");
        assertThat(normalized).doesNotContain("<script", "<svg", "<iframe", "encodedAttack", "rawAttack", "inAttribute",
            "eventAttack", "onerror=\"", "javascript:", "evil.example", "user:pass", "<style", "<form", "<template");
    }

    @Test void 코드와noparse는리터럴을보존하면서위험요소를제거하고HTML코드의BB블록탈출을막는다() {
        String literal = content.normalizeBbcode("[noparse]<b onclick='bad()'>[b]리터럴[/b]</b><script>bad()</script>[/noparse]");
        assertThat(literal).contains("[noparse]<b>[b]리터럴[/b]</b>[/noparse]").doesNotContain("onclick", "script", "bad()");
        String htmlCode = content.normalizeBbcode("<pre>[/code][img]https://clan.fastly.steamstatic.com/a.png[/img]</pre>");
        assertThat(htmlCode).isEqualTo("[code]\\[/code\\]\\[img\\]https://clan.fastly.steamstatic.com/a.png\\[/img\\][/code]");
    }

    @Test void HTML비디오는Steam주소만허용하고자동재생속성은옮기지않는다() {
        String normalized = content.normalizeBbcode("""
            <p>트레일러</p><video autoplay onplay="bad()" poster="https://clan.fastly.steamstatic.com/a.png">
              <source src="https://clan.fastly.steamstatic.com/a.webm" type="video/webm">
              <source src="https://clan.fastly.steamstatic.com/a.mp4" type="video/mp4">
              <source src="https://evil.example/a.mp4" type="video/mp4">
            </video>
            """);
        assertThat(normalized).contains("[video mp4=\"https://clan.fastly.steamstatic.com/a.mp4\" webm=\"https://clan.fastly.steamstatic.com/a.webm\" poster=\"https://clan.fastly.steamstatic.com/a.png\"][/video]")
            .doesNotContain("autoplay", "onplay", "evil.example", "<video");
    }

    @Test void 저장상한을넘으면태그나서로게이트를자르지않고평문폴백을선택한다() {
        assertThat(content.normalizeBbcode("a".repeat(200000))).hasSize(200000);
        assertThat(content.normalizeBbcode("a".repeat(200001))).isNull();
        var cleaned = content.clean("🎮".repeat(100001));
        assertThat(cleaned.bodyBbcode()).isNull();
        assertThat(cleaned.body()).doesNotContain("�");
        assertThat(content.normalizeBbcode("<script>" + "a".repeat(250000) + "</script><p>공지</p>"))
            .isEqualTo("[p]공지[/p]");
        assertThatThrownBy(() -> content.normalizeBbcode("a".repeat(1000001))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void 평문보정은BBCode를재구성하지않는다() {
        var cleaned = content.clean("[h2]제목[/h2][b]본문[/b][img]{STEAM_CLAN_IMAGE}/1/a.png[/img]");
        assertThat(cleaned.body()).contains("제목", "본문").doesNotContain("[h2]", "[b]", "[img]");
        assertThat(cleaned.bodyBbcode()).contains("[h2]제목[/h2]", "[b]본문[/b]");
        assertThat(content.reclean(cleaned.body()).bodyBbcode()).isNull();
    }

    @Test void 실제BG3와CS2픽스처는본문서식을보존하고안전한확장형BBCode를함께만든다() throws Exception {
        int count = 0;
        for (long appId : List.of(1086940L, 730L)) {
            try (var stream = getClass().getResourceAsStream("/fixtures/steam/" + appId + ".json")) {
                var items = new ObjectMapper().readTree(stream).path("appnews").path("newsitems");
                for (var item : items) {
                    var cleaned = content.clean(item.path("contents").asText());
                    assertThat(cleaned.bodyBbcode()).isNotBlank().hasSizeLessThanOrEqualTo(200000)
                        .doesNotContain("{STEAM_CLAN_IMAGE}", "{STEAM_CLAN_LOC_IMAGE}", "<script", "<iframe");
                    assertThat(cleaned.body()).doesNotContain("[img", "[video", "[h1]", "[/*]");
                    assertThat(cleaned.excerpt().codePointCount(0, cleaned.excerpt().length())).isLessThanOrEqualTo(250);
                    count++;
                }
            }
        }
        assertThat(count).isEqualTo(10);
    }
}
