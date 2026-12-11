package com.gamenews;

import com.gamenews.games.Game;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FeatureMigrationTest {
    @Test void V15_1_V16_V17은기존게임을보존하고영문명스토어오퍼아카이브상태를추가한다() throws Exception {
        String url = "jdbc:h2:mem:feature-migrations-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        migrate(url, "15");
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO games (id, name, steam_app_id) VALUES (1, '기존 게임', 570)");
        }

        migrate(url, "15.1");
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE games SET english_name = 'Existing Game' WHERE id = 1");
            try (var row = sql.executeQuery("SELECT english_name FROM games WHERE id = 1")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("english_name")).isEqualTo("Existing Game");
            }
        }

        migrate(url, "16");
        long snapshotId;
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                INSERT INTO game_price_snapshots (game_id, country_code, status, fetched_at, expires_at)
                VALUES (1, 'KR', 'AVAILABLE', CURRENT_TIMESTAMP, DATEADD('HOUR', 1, CURRENT_TIMESTAMP))
                """);
            try (var row = sql.executeQuery("SELECT id FROM game_price_snapshots WHERE game_id = 1 AND country_code = 'KR'")) {
                assertThat(row.next()).isTrue();
                snapshotId = row.getLong("id");
            }
            sql.executeUpdate("""
                INSERT INTO game_store_prices (snapshot_id, shop_id, shop_name, current_price_amount, regular_price_amount,
                    currency, discount_percent, voucher, drm_json, deal_url, sort_order)
                VALUES (""" + snapshotId + ", 61, 'Steam', 12000, 20000, 'KRW', 40, 'SAVE10', '[\"Steam\"]', 'https://store.example/deal', 0)");
            assertThatThrownBy(() -> sql.executeUpdate("""
                INSERT INTO game_store_prices (snapshot_id, shop_id, shop_name, current_price_amount, regular_price_amount,
                    currency, discount_percent, deal_url, sort_order)
                VALUES (""" + snapshotId + ", 61, 'Steam 중복', 13000, 20000, 'KRW', 35, 'https://store.example/duplicate', 1)"))
                .isInstanceOf(SQLException.class);
        }

        migrate(url, "17");
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement();
             var row = sql.executeQuery("SELECT archive_cursor_epoch, archive_exhausted, archive_checked_at FROM games WHERE id = 1")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getObject("archive_cursor_epoch")).isNull();
            assertThat(row.getBoolean("archive_exhausted")).isFalse();
            assertThat(row.getObject("archive_checked_at")).isNull();
        }
    }

    private static void migrate(String url, String target) {
        Flyway.configure().dataSource(url, "sa", "").target(target).load().migrate();
    }
}
