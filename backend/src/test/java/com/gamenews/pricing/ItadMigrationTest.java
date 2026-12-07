package com.gamenews.pricing;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItadMigrationTest {
    @Test void 기존게임과외부번호를보존하며국가별가격캐시를추가한다() throws Exception {
        String url = "jdbc:h2:mem:itad-migration-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("11").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                INSERT INTO games (id, name, steam_app_id, igdb_id, itad_id)
                VALUES (1, '기존 게임', 730, 2963, '018d937e-249c-7135-93e2-403cdfbe73cc'),
                       (2, '미연동 게임', 570, NULL, NULL)
                """);
        }

        Flyway.configure().dataSource(url, "sa", "").target("12").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            try (var game = sql.executeQuery("SELECT igdb_id, itad_id FROM games WHERE id=1")) {
                assertThat(game.next()).isTrue();
                assertThat(game.getLong("igdb_id")).isEqualTo(2963);
                assertThat(game.getString("itad_id")).isEqualTo("018d937e-249c-7135-93e2-403cdfbe73cc");
            }
            sql.executeUpdate("INSERT INTO games (id, name, steam_app_id) VALUES (3, '다른 미연동 게임', 440)");
            assertThatThrownBy(() -> sql.executeUpdate("""
                UPDATE games SET itad_id = '018d937e-249c-7135-93e2-403cdfbe73cc' WHERE id = 2
                """)).isInstanceOf(SQLException.class);

            sql.executeUpdate("""
                INSERT INTO game_price_snapshots (game_id, country_code, status, current_price_amount,
                    regular_price_amount, currency, fetched_at, expires_at)
                VALUES (1, 'KR', 'AVAILABLE', 38399.90, 47999.00, 'KRW', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
                       (1, 'US', 'NO_LISTING', NULL, NULL, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
            assertThatThrownBy(() -> sql.executeUpdate("""
                INSERT INTO game_price_snapshots (game_id, country_code, status, fetched_at, expires_at)
                VALUES (1, 'KR', 'UNMAPPED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """)).isInstanceOf(SQLException.class);
            try (var price = sql.executeQuery("SELECT current_price_amount FROM game_price_snapshots ORDER BY country_code")) {
                assertThat(price.next()).isTrue();
                assertThat(price.getBigDecimal("current_price_amount")).isEqualByComparingTo("38399.90");
                assertThat(price.next()).isTrue();
                assertThat(price.getBigDecimal("current_price_amount")).isNull();
            }

            try (var lease = sql.executeQuery("SELECT id, owner, lease_until FROM itad_sync_lease")) {
                assertThat(lease.next()).isTrue();
                assertThat(lease.getInt("id")).isEqualTo(1);
                assertThat(lease.getString("owner")).isNull();
                assertThat(lease.getObject("lease_until")).isNull();
                assertThat(lease.next()).isFalse();
            }
            sql.executeUpdate("DELETE FROM games WHERE id = 1");
            try (var prices = sql.executeQuery("SELECT COUNT(*) FROM game_price_snapshots")) {
                assertThat(prices.next()).isTrue();
                assertThat(prices.getInt(1)).isZero();
            }
        }
    }
}
