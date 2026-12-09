package com.gamenews.ingestion;

import com.gamenews.articles.TextExcerpt;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Entities;
import org.jsoup.parser.Parser;
import org.springframework.stereotype.Component;

@Component
public class SteamContent {
    private static final String CLAN = "https://clan.fastly.steamstatic.com/images/";
    private static final String CLAN_MACRO = "\\{STEAM_CLAN_(?:LOC_)?IMAGE\\}";
    private static final Pattern CLAN_PREFIX = Pattern.compile("(?i)^" + CLAN_MACRO + "/");
    private static final Pattern CLAN_REFERENCE = Pattern.compile("(?i)" + CLAN_MACRO + "(?:/[^\\s\\[\\]{}<>\"']+)?");
    private static final Pattern CLAN_URL = Pattern.compile("(?i)(?:" + CLAN_MACRO + "/|" + Pattern.quote(CLAN)
        + ")[^\\s\\[\\]{}<>\"']++");
    private static final Pattern IMAGE_EXTENSION = Pattern.compile("(?i)\\.(?:avif|gif|jpe?g|png|webp)(?:[?#]|$)");
    private static final String TAG_ARGUMENTS = "(?:[=\\t ](?:\"[^\"\\r\\n]*+\"|'[^'\\r\\n]*+'|[^\\[\\]\\r\\n])*+)?";
    private static final Pattern MEDIA = Pattern.compile("(?i)\\[(img|video|previewyoutube|youtube)(" + TAG_ARGUMENTS
        + ")\\](?:([^\\[]*+)\\[/\\1[\\t ]*\\])?");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z][a-zA-Z0-9_:-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"']+))");
    private static final Pattern TAG = Pattern.compile("(?i)\\[(?:/\\*|/?(?:h[1-6]|b|i|u|s|strike|url|list|olist|li|quote|spoiler|"
        + "table|tr|td|th|code|p|hr|img|video|carousel|expand|callout|eventdate|noparse|dynamiclink|previewyoutube|youtube)"
        + TAG_ARGUMENTS + ")\\]");

    public record Cleaned(String body, String bodyBbcode, String excerpt, String thumbnailUrl) {
        public Cleaned(String body, String excerpt, String thumbnailUrl) { this(body, null, excerpt, thumbnailUrl); }
    }
    private record MediaText(String text, String firstImage) {}

    public Cleaned clean(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 1_000_000) throw new IllegalArgumentException("뉴스 본문이 없거나 너무 큽니다.");
        var document = Jsoup.parse(stripMedia(unescapeBrackets(Parser.unescapeEntities(raw, false)), true).text());
        document.select("script,style,iframe,object,embed,svg,math,form,template,noscript").remove();
        String thumbnail = document.select("img[src]").stream().map(image -> imageUrl(image.attr("src")))
            .filter(Objects::nonNull).findFirst().orElse(null);
        document.select("img").remove();
        document.select("br,p,div,li,h1,h2,h3,h4,h5,h6,blockquote,tr").forEach(element -> element.appendText("\n"));
        var remainingMedia = stripMedia(unescapeBrackets(document.body().wholeText()), false);
        if (thumbnail == null) thumbnail = remainingMedia.firstImage();
        var plain = Jsoup.parse(stripTags(remainingMedia.text()));
        plain.select("script,style,iframe,object,embed,svg,math").remove();
        var cleaned = finish(plain.body().wholeText(), thumbnail, false);
        return new Cleaned(cleaned.body(), normalizeBbcode(raw), cleaned.excerpt(), cleaned.thumbnailUrl());
    }

    public String normalizeBbcode(String raw) { return SteamBbcodeNormalizer.normalize(raw); }

    public boolean hasLegacyMarkup(String text) {
        return text != null && (TAG.matcher(text).find() || CLAN_REFERENCE.matcher(text).find()
            || text.contains("[*]") || text.contains("\\[") || text.contains("\\]"));
    }

    public Cleaned reclean(String body) {
        if (body == null || body.length() > 100_000) throw new IllegalArgumentException("저장된 뉴스 본문을 정제할 수 없습니다.");
        // 저장된 평문은 HTML로 다시 해석하지 않는다.
        var media = stripMedia(unescapeBrackets(body), false);
        return finish(stripTags(media.text()), media.firstImage(), true);
    }

    private static MediaText stripMedia(String value, boolean renderImages) {
        var matcher = MEDIA.matcher(value);
        var text = new StringBuilder(value.length());
        String firstImage = null;
        while (matcher.find()) {
            String url = matcher.group(1).equalsIgnoreCase("img") ? bbcodeImage(matcher.group(2), matcher.group(3)) : null;
            if (firstImage == null) firstImage = url;
            String replacement = renderImages && url != null ? "<img src=\"" + Entities.escape(url) + "\">" : " ";
            matcher.appendReplacement(text, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(text);
        return new MediaText(text.toString(), firstImage);
    }

    private static String bbcodeImage(String arguments, String body) {
        if (arguments.startsWith("=")) {
            String url = imageUrl(unquote(arguments.substring(1).strip()));
            if (url != null) return url;
        } else {
            var attributes = ATTRIBUTE.matcher(arguments);
            while (attributes.find()) {
                if (!attributes.group(1).equalsIgnoreCase("src")) continue;
                for (int group = 2; group <= 4; group++) {
                    String url = imageUrl(attributes.group(group));
                    if (url != null) return url;
                }
            }
        }
        return imageUrl(body);
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && (value.charAt(0) == '\'' || value.charAt(0) == '"')
            && value.charAt(value.length() - 1) == value.charAt(0)) return value.substring(1, value.length() - 1);
        return value;
    }

    private static String imageUrl(String value) {
        return value == null ? null : safeImage(CLAN_PREFIX.matcher(value.strip()).replaceFirst(CLAN));
    }

    private static String unescapeBrackets(String value) {
        return value.replace("\\[", "[").replace("\\]", "]");
    }

    private static String stripTags(String value) {
        return TAG.matcher(value).replaceAll(" ").replace("[*]", "\n• ");
    }

    private static Cleaned finish(String body, String thumbnail, boolean legacy) {
        var marker = CLAN_URL.matcher(body);
        while (thumbnail == null && marker.find()) {
            if (IMAGE_EXTENSION.matcher(marker.group()).find()) thumbnail = imageUrl(marker.group());
        }
        String text = CLAN_REFERENCE.matcher(body).replaceAll(" ").replace("\r\n", "\n").replace('\r', '\n')
            .replaceAll("[\\p{Zs}\\t\\x0B\\f]+", " ").replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").strip();
        if (text.isBlank()) {
            if (!legacy) throw new IllegalArgumentException("정제 후 뉴스 본문이 비어 있습니다.");
            text = "본문은 원문에서 확인해 주세요.";
        }
        // 글자 경계와 DB 문자 길이를 모두 지키며 원문 링크로 이어 읽을 수 있게 한다.
        if (text.length() > 100000) text = text.substring(0, Character.isHighSurrogate(text.charAt(99999)) ? 99999 : 100000);
        return new Cleaned(text, TextExcerpt.of(text), thumbnail);
    }

    public String title(String raw) { return raw == null ? "" : Jsoup.parse(Parser.unescapeEntities(raw, false)).text().strip(); }
    public static String safeImage(String value) {
        if (value == null || value.length() > 2048) return null;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            boolean allowed = host.equals("steamstatic.com") || host.endsWith(".steamstatic.com")
                || host.equals("steamusercontent.com") || host.endsWith(".steamusercontent.com")
                || host.equals("steamcdn-a.akamaihd.net");
            return allowed && "https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null ? uri.toASCIIString() : null;
        } catch (IllegalArgumentException error) { return null; }
    }
}
