package com.gamenews.igdb;

import com.fasterxml.jackson.databind.*;
import com.gamenews.common.Limits;
import com.gamenews.common.SafeUrls;
import com.gamenews.common.http.ExternalHttpSupport;
import com.gamenews.common.text.TextExcerpt;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class IgdbClient implements IgdbGateway {
    public static final URI ENDPOINT = URI.create("https://api.igdb.com/v4/");
    private final ObjectMapper json;
    private final IgdbProperties properties;
    private final TwitchTokenProvider tokens;
    private final IgdbRateLimiter limiter;
    private final ExternalHttpSupport http;
    private final URI endpoint;
    private final BiConsumer<String, JsonNode> responseRecorder;

    public IgdbClient(ObjectMapper json, IgdbProperties properties, TwitchTokenProvider tokens, IgdbRateLimiter limiter) {
        this(json, properties, tokens, limiter, ENDPOINT,
            new ExternalHttpSupport(properties.getTimeoutMs(), properties.getMaxRetries(), Limits.MAX_EXTERNAL_RESPONSE_BYTES));
    }
    @Autowired
    public IgdbClient(ObjectMapper json, IgdbProperties properties, TwitchTokenProvider tokens, IgdbRateLimiter limiter,
                      ExternalHttpSupport http) {
        this(json, properties, tokens, limiter, ENDPOINT, http);
    }
    IgdbClient(ObjectMapper json, IgdbProperties properties, TwitchTokenProvider tokens, IgdbRateLimiter limiter,
               URI endpoint, ExternalHttpSupport http) {
        this(json, properties, tokens, limiter, endpoint, http, (path, response) -> {});
    }
    IgdbClient(ObjectMapper json, IgdbProperties properties, TwitchTokenProvider tokens, IgdbRateLimiter limiter,
               URI endpoint, ExternalHttpSupport http, BiConsumer<String, JsonNode> responseRecorder) {
        this.json = json;
        this.properties = properties;
        this.tokens = tokens;
        this.limiter = limiter;
        this.endpoint = endpoint;
        this.http = http;
        this.responseRecorder = responseRecorder;
    }
    @Override public boolean available() { return properties.available(); }

    @Override public Map<Long, Metadata> fetch(List<Long> steamAppIds) {
        if (!available()) throw new IgdbException("IGDB 동기화가 비활성화되었거나 인증 설정이 없습니다.");
        if (steamAppIds == null || steamAppIds.stream().anyMatch(id -> id == null || id <= 0 || id > Limits.MAX_STEAM_APP_ID)) {
            throw new IgdbException("Steam 게임 번호가 올바르지 않습니다.");
        }
        var result = new LinkedHashMap<Long, Metadata>();
        var ids = steamAppIds.stream().distinct().toList();
        for (int start = 0; start < ids.size(); start += 20) {
            var batch = ids.subList(start, Math.min(ids.size(), start + 20));
            var mapped = externalMappings(batch);
            if (mapped.isEmpty()) continue;
            String igdbIds = mapped.values().stream().distinct().map(String::valueOf).collect(Collectors.joining(","));
            var details = request("games", "fields id,name,summary,first_release_date,genres.name,platforms.name,cover.image_id,"
                + "websites.url,websites.type.type,"
                + "involved_companies.developer,involved_companies.publisher,involved_companies.supporting,"
                + "involved_companies.company.id,involved_companies.company.name,involved_companies.company.description,"
                + "involved_companies.company.websites.url,involved_companies.company.websites.type.type; where id = (" + igdbIds + "); limit 20;");
            var metadata = new HashMap<Long, Metadata>();
            for (var game : details) {
                Long id = positiveId(game.path("id"));
                if (id == null || !mapped.containsValue(id) || metadata.containsKey(id)) {
                    throw new IgdbException("IGDB 게임 상세 응답의 식별자가 올바르지 않습니다.");
                }
                metadata.put(id, parseMetadata(id, game));
            }
            for (var mapping : mapped.entrySet()) {
                Metadata value = metadata.get(mapping.getValue());
                if (value == null) throw new IgdbException("IGDB에서 매핑된 게임 상세 정보를 반환하지 않았습니다.");
                result.put(mapping.getKey(), value);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private Map<Long, Long> externalMappings(List<Long> batch) {
        String uids = batch.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(","));
        var response = request("external_games", "fields game,uid,external_game_source; where external_game_source = 1 & uid = ("
            + uids + "); limit 500;");
        // 상한에 도달하면 뒤에 모호한 매핑이 더 있을 수 있으므로 추측하지 않는다.
        if (response.size() >= 500) throw new IgdbException("IGDB 외부 매핑 응답이 조회 상한에 도달했습니다.");
        var candidates = new HashMap<Long, Set<Long>>();
        for (var mapping : response) {
            if (!mapping.path("uid").isTextual() || !mapping.path("uid").asText().matches("[1-9][0-9]{0,9}")) continue;
            long steamId;
            try { steamId = Long.parseLong(mapping.path("uid").asText()); }
            catch (NumberFormatException invalid) { continue; }
            if (!batch.contains(steamId)) continue;
            Long source = positiveId(mapping.path("external_game_source"));
            Long gameId = positiveId(mapping.path("game"));
            if (source == null || source != 1 || gameId == null) {
                throw new IgdbException("IGDB 외부 매핑 응답 형식이 올바르지 않습니다.");
            }
            candidates.computeIfAbsent(steamId, ignored -> new HashSet<>()).add(gameId);
        }
        var result = new LinkedHashMap<Long, Long>();
        for (Long steamId : batch) {
            Set<Long> matches = candidates.getOrDefault(steamId, Set.of());
            if (matches.size() == 1) result.put(steamId, matches.iterator().next());
        }
        return result;
    }

    private JsonNode request(String path, String query) {
        for (int authAttempt = 0; authAttempt < 2; authAttempt++) {
            String token = tokens.accessToken();
            var request = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Client-ID", properties.getClientId()).header("Authorization", "Bearer " + token)
                .header("Accept", "application/json").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(query)).build();
            HttpResponse<byte[]> response;
            try { response = http.send(request, limiter::acquire, properties.getMaxRetries(), Limits.MAX_EXTERNAL_RESPONSE_BYTES); }
            catch (ExternalHttpSupport.FetchException error) { throw new IgdbException(error.getMessage()); }
            if (response.statusCode() == 401) {
                tokens.invalidate(token);
                if (authAttempt == 0) continue;
            }
            if (response.statusCode() != 200) throw new IgdbException("IGDB HTTP " + response.statusCode() + " 오류로 동기화에 실패했습니다.");
            try {
                JsonNode parsed = json.readTree(response.body());
                if (parsed == null || !parsed.isArray() || parsed.size() > 500) throw new IgdbException("IGDB 응답 목록 형식이 올바르지 않습니다.");
                responseRecorder.accept(path, parsed.deepCopy());
                return parsed;
            } catch (java.io.IOException error) { throw new IgdbException("IGDB 응답 JSON을 읽을 수 없습니다."); }
        }
        throw new IgdbException("IGDB 인증에 실패했습니다.");
    }

    private Metadata parseMetadata(long id, JsonNode game) {
        String image = text(game.path("cover").path("image_id"), 120);
        if (image != null && !image.matches("[A-Za-z0-9_-]{1,120}")) image = null;
        LocalDate release = null;
        var releaseNode = game.path("first_release_date");
        if (releaseNode.isIntegralNumber() && releaseNode.canConvertToLong()) {
            try {
                LocalDate candidate = Instant.ofEpochSecond(releaseNode.asLong()).atOffset(ZoneOffset.UTC).toLocalDate();
                if (candidate.getYear() >= 1 && candidate.getYear() <= 9999) release = candidate;
            } catch (DateTimeException ignored) { /* 누락된 출시일과 동일하게 취급한다. */ }
        }
        var companies = new LinkedHashMap<Long, CompanyData>();
        var involved = game.path("involved_companies");
        if (involved.isArray()) {
            for (var relation : involved) {
                var company = relation.path("company");
                Long companyId = positiveId(company.path("id"));
                if (companyId == null) continue;
                var old = companies.get(companyId);
                String name = text(company.path("name"), 200);
                if (name == null && old != null) name = old.name();
                if (name == null) continue;
                boolean developer = relation.path("developer").isBoolean() && relation.path("developer").asBoolean();
                boolean publisher = relation.path("publisher").isBoolean() && relation.path("publisher").asBoolean();
                boolean supporting = relation.path("supporting").isBoolean() && relation.path("supporting").asBoolean();
                if (!developer && !publisher && !supporting) continue;
                String description = text(company.path("description"), 100000);
                String website = officialWebsite(company.path("websites"));
                companies.put(companyId, new CompanyData(companyId, name,
                    description != null || old == null ? description : old.description(),
                    website != null || old == null ? website : old.websiteUrl(), developer || old != null && old.developer(),
                    publisher || old != null && old.publisher(), supporting || old != null && old.supporting()));
            }
        }
        return new Metadata(id, text(game.path("summary"), 100000), release, image,
            names(game.path("genres")), names(game.path("platforms")), officialWebsite(game.path("websites")),
            List.copyOf(companies.values()), text(game.path("name"), 150));
    }

    private List<String> names(JsonNode values) {
        var names = new ArrayList<String>();
        if (values.isArray()) for (var value : values) {
            String name = text(value.path("name"), 150);
            if (name == null || names.contains(name)) continue;
            names.add(name);
            try {
                if (json.writeValueAsString(names).length() > 500) { names.removeLast(); break; }
            } catch (java.io.IOException invalid) { throw new IgdbException("IGDB 분류 목록을 저장할 수 없습니다."); }
        }
        return List.copyOf(names);
    }

    private static Long positiveId(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() > 0 ? value.asLong() : null;
    }
    private static String text(JsonNode value, int max) {
        if (!value.isTextual() || value.asText().isBlank()) return null;
        String text = value.asText().strip();
        return TextExcerpt.limit(text, max);
    }
    private static String officialWebsite(JsonNode websites) {
        if (!websites.isArray()) return null;
        String steam = null;
        for (var site : websites) {
            String url = site.path("url").isTextual() ? safeHttps(site.path("url").asText()) : null;
            if (url == null) continue;
            var type = site.path("type");
            boolean official = "official".equalsIgnoreCase(type.path("type").asText())
                || site.path("category").asInt(-1) == 1;
            if (official) return url;
            if ("store.steampowered.com".equalsIgnoreCase(URI.create(url).getHost())) steam = url;
        }
        return steam;
    }
    private static String safeHttps(String url) {
        return SafeUrls.https(url, SafeUrls.MAX_URL_LENGTH);
    }
}
