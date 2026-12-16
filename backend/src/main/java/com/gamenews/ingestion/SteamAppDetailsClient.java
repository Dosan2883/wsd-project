package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.Limits;
import com.gamenews.common.SafeUrls;
import com.gamenews.common.concurrent.MinIntervalRateLimiter;
import com.gamenews.common.http.ExternalHttpSupport;
import com.gamenews.common.text.TextExcerpt;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SteamAppDetailsClient {
    public record Details(
        String summary,
        LocalDate releaseDate,
        List<String> genres,
        List<String> platforms,
        String headerImageUrl,
        String officialUrl,
        List<String> developers,
        List<String> publishers,
        String englishName,
        String localizedName
    ) {
        public Details(
            String summary,
            LocalDate releaseDate,
            List<String> genres,
            List<String> platforms,
            String headerImageUrl,
            String officialUrl,
            List<String> developers,
            List<String> publishers,
            String englishName
        ) {
            this(summary, releaseDate, genres, platforms, headerImageUrl, officialUrl, developers, publishers, englishName, null);
        }
    }

    private static final URI ENDPOINT = URI.create("https://store.steampowered.com/api/appdetails");
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final List<DateTimeFormatter> RELEASE_DATES = List.of(
        "uuuu년[ ]M월[ ]d일", "uuuu.[ ]M.[ ]d[.]", "uuuu-M-d", "MMM d, uuuu", "MMMM d, uuuu",
        "d MMM[,] uuuu", "d MMMM[,] uuuu").stream()
        .map(pattern -> new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
            .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT))
        .toList();

    private final ObjectMapper json;
    private final URI endpoint;
    private final ExternalHttpSupport http;
    private final MinIntervalRateLimiter limiter = new MinIntervalRateLimiter(1, 300, false);

    public SteamAppDetailsClient(ObjectMapper json) {
        this(json, ENDPOINT, new ExternalHttpSupport((int) TIMEOUT.toMillis(), 0, Limits.MAX_EXTERNAL_RESPONSE_BYTES));
    }

    @Autowired
    public SteamAppDetailsClient(ObjectMapper json, ExternalHttpSupport http) {
        this(json, ENDPOINT, http);
    }

    SteamAppDetailsClient(ObjectMapper json, URI endpoint, ExternalHttpSupport http) {
        this.json = json;
        this.endpoint = endpoint;
        this.http = http;
    }

    public Optional<Details> fetch(long appId) {
        return fetch(appId, true);
    }

    public Optional<Details> fetchLocalizedDetails(long appId) {
        return fetch(appId, false);
    }

    public Optional<String> fetchLocalizedName(long appId) {
        return fetchLocalizedDetails(appId)
            .map(Details::localizedName)
            .filter(name -> name != null && !name.isBlank());
    }

    private Optional<Details> fetch(long appId, boolean includeEnglishName) {
        if (appId <= 0 || appId > Limits.MAX_STEAM_APP_ID) {
            throw new IllegalArgumentException("Steam 게임 번호가 올바르지 않습니다.");
        }
        var uri = URI.create(endpoint + "?appids=" + appId + "&l=koreana&cc=kr");
        var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT)
            .header("Accept", "application/json").header("User-Agent", "GameLog-News/0.1").GET().build();
        var response = http.send(request, limiter::acquire, 0, Limits.MAX_EXTERNAL_RESPONSE_BYTES);
        if (response.statusCode() != 200) {
            throw new ExternalHttpSupport.FetchException("Steam 게임 상세 HTTP " + response.statusCode() + " 오류");
        }
        try {
            JsonNode root = json.readTree(response.body());
            if (root == null || !root.isObject()) {
                throw new ExternalHttpSupport.FetchException("Steam 게임 상세 응답 형식이 올바르지 않습니다.");
            }
            JsonNode app = root.path(Long.toString(appId));
            JsonNode data = app.path("data");
            if (!app.path("success").booleanValue() || !data.isObject() || data.isEmpty()) return Optional.empty();

            JsonNode returnedId = data.path("steam_appid");
            if (!returnedId.isMissingNode() && (!returnedId.isIntegralNumber() || !returnedId.canConvertToLong()
                || returnedId.longValue() != appId)) {
                throw new ExternalHttpSupport.FetchException("Steam 게임 상세 응답의 게임 번호가 올바르지 않습니다.");
            }
            String localizedName = name(data.path("name"));
            String englishName = includeEnglishName ? englishName(appId) : null;
            return Optional.of(new Details(
                summary(data.path("short_description")),
                releaseDate(data.path("release_date").path("date")),
                names(data.path("genres"), item -> item.path("description"), 150),
                platforms(data.path("platforms")),
                SteamContent.safeImage(safeHttps(data.path("header_image"))),
                safeHttps(data.path("website")),
                names(data.path("developers"), Function.identity(), 200),
                names(data.path("publishers"), Function.identity(), 200),
                englishName,
                localizedName
            ));
        } catch (IOException error) {
            throw new ExternalHttpSupport.FetchException("Steam 게임 상세 응답 JSON을 읽을 수 없습니다.");
        }
    }

    private String englishName(long appId) {
        var request = HttpRequest.newBuilder(URI.create(endpoint + "?appids=" + appId + "&l=english&cc=us"))
            .timeout(TIMEOUT).header("Accept", "application/json").header("User-Agent", "GameLog-News/0.1").GET().build();
        try {
            var response = http.send(request, limiter::acquire, 0, Limits.MAX_EXTERNAL_RESPONSE_BYTES);
            if (response.statusCode() != 200) return null;
            JsonNode root = json.readTree(response.body());
            JsonNode app = root == null ? null : root.path(Long.toString(appId));
            JsonNode data = app == null ? null : app.path("data");
            if (app == null || !app.path("success").booleanValue() || data == null || !data.isObject()) return null;
            JsonNode returnedId = data.path("steam_appid");
            if (!returnedId.isMissingNode() && (!returnedId.isIntegralNumber() || !returnedId.canConvertToLong()
                || returnedId.longValue() != appId)) return null;
            return name(data.path("name"));
        } catch (ExternalHttpSupport.FetchException | IOException error) {
            return null;
        }
    }

    private static String name(JsonNode value) {
        String raw = text(value);
        if (raw == null) return null;
        String cleaned = raw.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
        return cleaned.isBlank() ? null : TextExcerpt.limit(cleaned, 150);
    }

    private static String summary(JsonNode value) {
        String html = text(value);
        if (html == null) return null;

        var document = Jsoup.parseBodyFragment(html);
        document.select("script,style,iframe,object,embed,svg,math,form,template,noscript").remove();
        String clean = document.body().text();
        return clean.isBlank() ? null : TextExcerpt.limit(clean, 100_000);
    }

    private static LocalDate releaseDate(JsonNode value) {
        String date = text(value);
        if (date == null) return null;
        date = date.replaceAll("[\\p{Zs}\\s]+", " ");
        for (DateTimeFormatter format : RELEASE_DATES) {
            try {
                LocalDate parsed = LocalDate.parse(date, format);
                if (parsed.getYear() >= 1 && parsed.getYear() <= 9999) return parsed;
            } catch (DateTimeParseException ignored) {
                // 날짜 전체를 해석할 수 있는 형식만 사용한다.
            }
        }
        return null;
    }

    private static List<String> platforms(JsonNode values) {
        var platforms = new ArrayList<String>(3);
        if (values.path("windows").booleanValue()) platforms.add("Windows");
        if (values.path("mac").booleanValue()) platforms.add("Mac");
        if (values.path("linux").booleanValue()) platforms.add("Linux");
        return List.copyOf(platforms);
    }

    private static List<String> names(JsonNode values, Function<JsonNode, JsonNode> label, int maxLength) {
        if (!values.isArray()) return List.of();
        var result = new LinkedHashSet<String>();
        for (var value : values) {
            String name = text(label.apply(value));
            if (name != null) result.add(TextExcerpt.limit(name, maxLength));
        }
        return List.copyOf(result);
    }

    private static String text(JsonNode value) {
        return value.isTextual() && !value.textValue().isBlank() ? value.textValue().strip() : null;
    }

    private static String safeHttps(JsonNode value) {
        String url = text(value);
        return SafeUrls.https(url, SafeUrls.MAX_URL_LENGTH);
    }
}
