package com.gamenews.ingestion;

import com.gamenews.common.http.ExternalHttpSupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SteamAppDetailsClientTest {
    @Test void 한국어게임정보를평문으로정제하고안전한링크만보관한다() throws Exception {
        String response = """
            {"42":{"success":true,"data":{
                "steam_appid":42,"name":"전략 게임","short_description":"<p>게임 소개</p><script>숨김</script>",
                "release_date":{"date":"2025년 1월 2일"},"genres":[{"description":"전략"}],
                "platforms":{"windows":true,"linux":true,"mac":false},
                "header_image":"https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/42/header.jpg",
                "website":"http://example.com","developers":["개발사"],"publishers":["배급사"]
            }}}
            """;
        var bytes = response.getBytes(StandardCharsets.UTF_8);
        var queries = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/appdetails", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            try (exchange) {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/appdetails");
            var client = new SteamAppDetailsClient(new ObjectMapper(), endpoint, new ExternalHttpSupport(1000, 0, 4096));
            var details = client.fetch(42).orElseThrow();
            assertThat(queries).containsExactly("appids=42&l=koreana&cc=kr", "appids=42&l=english&cc=us");
            assertThat(details.localizedName()).isEqualTo("전략 게임");
            assertThat(details.englishName()).isEqualTo("전략 게임");
            assertThat(details.summary()).isEqualTo("게임 소개");
            assertThat(details.releaseDate()).isEqualTo(LocalDate.of(2025, 1, 2));
            assertThat(details.genres()).containsExactly("전략");
            assertThat(details.platforms()).containsExactly("Windows", "Linux");
            assertThat(details.developers()).containsExactly("개발사");
            assertThat(details.publishers()).containsExactly("배급사");
            assertThat(details.headerImageUrl()).endsWith("/42/header.jpg");
            assertThat(details.officialUrl()).isNull();

            queries.clear();
            assertThat(client.fetchLocalizedName(42)).contains("전략 게임");
            assertThat(queries).containsExactly("appids=42&l=koreana&cc=kr");
        } finally {
            server.stop(0);
        }
    }
}
