package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class SteamContentTest {
    private final SteamContent content = new SteamContent();
    @Test void 비비코드와HTML을제거하고첫Steam이미지를추출한다() {
        var clean = content.clean("[h1]업데이트[/h1]<p>[b]내용[/b] &amp; 안내</p>[url=https://example.com]자세히[/url][img]{STEAM_CLAN_IMAGE}/123/first.jpg[/img][img]{STEAM_CLAN_IMAGE}/123/second.jpg[/img]<script>나쁜 스크립트</script>");
        assertThat(clean.body()).contains("업데이트", "내용", "& 안내", "자세히").doesNotContain("[h1]", "[url", "[img]", "<p>", "나쁜 스크립트", "first.jpg");
        assertThat(clean.thumbnailUrl()).isEqualTo("https://clan.fastly.steamstatic.com/images/123/first.jpg");
    }
    @Test void 인코딩된스크립트와위험한이미지주소를버린다() {
        var clean = content.clean("&lt;script&gt;실행 금지&lt;/script&gt;<img src='javascript:alert(1)'><img src='https://evil.example/image.jpg'><p>안전한 안내</p>");
        assertThat(clean.body()).isEqualTo("안전한 안내");
        assertThat(clean.thumbnailUrl()).isNull();
        assertThat(SteamContent.safeImage("https://steamstatic.com.evil.example/a.jpg")).isNull();
        assertThat(SteamContent.safeImage("https://user:pass@clan.fastly.steamstatic.com/a.jpg")).isNull();
    }
    @Test void 속성형이미지와미디어를제거하면서기사내용을보존한다() {
        var clean = content.clean("""
            [img src="https://evil.example/invalid.png"][/img]
            [img alt='업데이트 [미리보기] 이미지' src="{STEAM_CLAN_LOC_IMAGE}/123/first.png"] 업데이트
            [video webm="{STEAM_CLAN_IMAGE}/123/movie.webm"]https://clan.fastly.steamstatic.com/images/123/movie.webm[/video]
            [carousel autoplay=true][img]{STEAM_CLAN_IMAGE}/123/second.jpg[/img]설명[/carousel]
            [expand title="기능"][callout type=info][eventdate start=123][noparse format=plain]
            [dynamiclink href="https://store.steampowered.com"]패치 내용[/dynamiclink]
            [/noparse][/eventdate][/callout][/expand]
            [previewyoutube id=someId]https://youtu.be/someId[/previewyoutube][youtube]https://youtu.be/anotherId[/youtube]
            [*]\\[ 애니메이션 \\][/*]
            """);
        assertThat(clean.thumbnailUrl()).isEqualTo("https://clan.fastly.steamstatic.com/images/123/first.png");
        assertThat(clean.body()).contains("업데이트", "설명", "패치 내용", "• [ 애니메이션 ]");
        assertThat(clean.body()).doesNotContain("[img", "[video", "movie.webm", "[carousel", "[expand", "[callout",
            "[eventdate", "[noparse", "[dynamiclink", "[previewyoutube", "[youtube", "youtu.be", "[/*]", "{STEAM_CLAN_");
        assertThat(clean.excerpt()).doesNotContain("[img", "movie.webm", "[/*]");
    }
    @ParameterizedTest
    @ValueSource(strings = {"[img src='{STEAM_CLAN_IMAGE}/123/cover.png'][/img]",
        "[img src={STEAM_CLAN_IMAGE}/123/cover.png]", "[img={STEAM_CLAN_IMAGE}/123/cover.png]",
        "[img=450x250]{STEAM_CLAN_IMAGE}/123/cover.png[/img]", "[img]{STEAM_CLAN_IMAGE}/123/cover.png[/img]"})
    void 지원하는이미지태그형식에서썸네일을추출한다(String tag) {
        var clean = content.clean("공지 " + tag);
        assertThat(clean.body()).isEqualTo("공지");
        assertThat(clean.thumbnailUrl()).isEqualTo("https://clan.fastly.steamstatic.com/images/123/cover.png");
    }
    @Test void 저장기사보정은평문을재해석하지않으며반복해도결과가같다() {
        String body = "공지 [지도] a < b &amp; <장비> [img src='{STEAM_CLAN_LOC_IMAGE}/123/cover.png'][/img][/*]";
        assertThat(content.hasLegacyMarkup(body)).isTrue();
        var clean = content.reclean(body);
        assertThat(clean.body()).isEqualTo("공지 [지도] a < b &amp; <장비>");
        assertThat(clean.thumbnailUrl()).isEqualTo("https://clan.fastly.steamstatic.com/images/123/cover.png");
        assertThat(content.hasLegacyMarkup(clean.body())).isFalse();
        assertThat(content.reclean(clean.body()).body()).isEqualTo(clean.body());
        assertThat(content.reclean("[video]https://example.com/a.mp4[/video]").body()).isEqualTo("본문은 원문에서 확인해 주세요.");
    }
    @Test void 발췌문은유니코드문자경계를지켜250자로제한한다() {
        var clean = content.clean("🎮".repeat(400));
        assertThat(clean.excerpt().codePointCount(0, clean.excerpt().length())).isEqualTo(250);
        assertThat(clean.excerpt()).endsWith("…").doesNotContain("�");
    }
    @ParameterizedTest @ValueSource(strings = {"", " ", "<script>내용 없음</script>", "[img]{STEAM_CLAN_IMAGE}/1/a.jpg[/img]"})
    void 비어있는정제결과는거절한다(String raw) { assertThatThrownBy(() -> content.clean(raw)).isInstanceOf(IllegalArgumentException.class); }
    @Test void 실제응답25건의정제결과가평문이고발췌가저장범위안에있다() throws Exception {
        int checked = 0;
        for (var game : SteamCatalog.GAMES) {
            try (var file = getClass().getResourceAsStream("/fixtures/steam/" + game.appId() + ".json")) {
                var items = new ObjectMapper().readTree(file).path("appnews").path("newsitems");
                for (var item : items) {
                    var clean = content.clean(item.path("contents").asText());
                    assertThat(clean.body()).doesNotContain("[h1]", "[/h1]", "[img", "[/img]", "[video", "[/video]", "[/*]",
                        "{STEAM_CLAN_IMAGE}", "{STEAM_CLAN_LOC_IMAGE}", "<script", "<p>");
                    assertThat(clean.excerpt().codePointCount(0, clean.excerpt().length())).isLessThanOrEqualTo(250);
                    checked++;
                }
            }
        }
        assertThat(checked).isEqualTo(25);
    }
}
