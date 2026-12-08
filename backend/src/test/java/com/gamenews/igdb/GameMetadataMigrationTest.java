package com.gamenews.igdb;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GameMetadataMigrationTest {
    @Test void V12의IGDB캐시와회사관계를보존하고번호만등록된게임은미수집으로둔다() throws Exception {
        String url = "jdbc:h2:mem:metadata-v13-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("12").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                INSERT INTO games(id, name, steam_app_id, igdb_id, itad_id, summary, cover_image_id, igdb_sync_status, igdb_synced_at)
                VALUES (1, '기존 캐시', 570, 2963, '가격 매핑', '기존 소개', 'co_test', 'UNMAPPED', CURRENT_TIMESTAMP),
                       (2, '번호만 등록', 730, 1372, NULL, NULL, NULL, 'PENDING', NULL),
                       (3, '회사만 등록', 578080, 27789, NULL, NULL, NULL, 'PENDING', NULL)
                """);
            sql.executeUpdate("INSERT INTO companies(id, igdb_company_id, name, updated_at) VALUES (1, 100, '기존 회사', CURRENT_TIMESTAMP)");
            sql.executeUpdate("INSERT INTO game_companies(game_id, company_id, developer) VALUES (3, 1, TRUE)");
        }

        Flyway.configure().dataSource(url, "sa", "").target("13").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            try (var data = sql.executeQuery("""
                SELECT metadata_source, summary, cover_image_id, igdb_sync_status, itad_id, header_image_url
                FROM games ORDER BY id
                """)) {
                assertThat(data.next()).isTrue();
                assertThat(data.getString("metadata_source")).isEqualTo("IGDB");
                assertThat(data.getString("summary")).isEqualTo("기존 소개");
                assertThat(data.getString("cover_image_id")).isEqualTo("co_test");
                assertThat(data.getString("igdb_sync_status")).isEqualTo("UNMAPPED");
                assertThat(data.getString("itad_id")).isEqualTo("가격 매핑");
                assertThat(data.getString("header_image_url")).isNull();
                assertThat(data.next()).isTrue();
                assertThat(data.getString("metadata_source")).isEqualTo("NONE");
                assertThat(data.next()).isTrue();
                assertThat(data.getString("metadata_source")).isEqualTo("IGDB");
            }
            try (var company = sql.executeQuery("""
                SELECT companies.igdb_company_id, companies.name, game_companies.developer
                FROM companies JOIN game_companies ON game_companies.company_id = companies.id WHERE game_companies.game_id = 3
                """)) {
                assertThat(company.next()).isTrue();
                assertThat(company.getLong("igdb_company_id")).isEqualTo(100);
                assertThat(company.getString("name")).isEqualTo("기존 회사");
                assertThat(company.getBoolean("developer")).isTrue();
            }
        }
    }
}
