package com.gamenews.bookmarks;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GameBookmarkMigrationTest {
    @Test void 뉴스즐겨찾기를게임별로합치고미분류를제외하며좋아요와원문을보존한다() throws Exception {
        String url = "jdbc:h2:mem:bookmarks-v14-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("13").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                INSERT INTO users (id, email, password_hash, role, status, created_at)
                VALUES (1, 'first@example.com', '테스트 해시', 'USER', 'ACTIVE', CURRENT_TIMESTAMP),
                       (2, 'second@example.com', '테스트 해시', 'USER', 'ACTIVE', CURRENT_TIMESTAMP)
                """);
            sql.executeUpdate("INSERT INTO games (id, name, steam_app_id) VALUES (1, '같은 게임', 570), (2, '다른 게임', 730)");
            sql.executeUpdate("""
                INSERT INTO articles (id, source_id, game_id, external_key, title, body, excerpt, original_url,
                                      published_at, created_at, status)
                VALUES (1, (SELECT id FROM sources WHERE code = 'rss-pcgamer'), 1, 'one', '공개 기사', '원문 보존', '발췌', 'https://example.com/one', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'PUBLISHED'),
                       (2, (SELECT id FROM sources WHERE code = 'rss-pcgamer'), 1, 'two', '숨김 기사', '숨긴 원문 보존', '발췌', 'https://example.com/two', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'HIDDEN'),
                       (3, (SELECT id FROM sources WHERE code = 'rss-pcgamer'), NULL, 'none', '미분류', '미분류 원문', '발췌', 'https://example.com/none', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'PUBLISHED'),
                       (4, (SELECT id FROM sources WHERE code = 'rss-pcgamer'), 2, 'other', '다른 게임 기사', '다른 원문', '발췌', 'https://example.com/other', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'PUBLISHED')
                """);
            sql.executeUpdate("""
                INSERT INTO bookmarks (user_id, article_id, created_at)
                VALUES (1, 1, TIMESTAMP WITH TIME ZONE '2026-12-01 00:00:00+00'),
                       (1, 2, TIMESTAMP WITH TIME ZONE '2026-12-03 00:00:00+00'),
                       (1, 3, TIMESTAMP WITH TIME ZONE '2026-12-04 00:00:00+00'),
                       (1, 4, TIMESTAMP WITH TIME ZONE '2026-12-02 00:00:00+00'),
                       (2, 1, TIMESTAMP WITH TIME ZONE '2026-12-05 00:00:00+00')
                """);
            sql.executeUpdate("INSERT INTO article_likes (user_id, article_id, created_at) VALUES (1, 1, CURRENT_TIMESTAMP)");
        }

        Flyway.configure().dataSource(url, "sa", "").target("14").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            var migrated = new ArrayList<String>();
            try (var rows = sql.executeQuery("SELECT user_id, game_id, created_at FROM game_bookmarks ORDER BY user_id, game_id")) {
                while (rows.next()) {
                    migrated.add(rows.getLong("user_id") + ":" + rows.getLong("game_id") + ":"
                        + rows.getObject("created_at", java.time.OffsetDateTime.class).toInstant());
                }
            }
            assertThat(migrated).containsExactly("1:1:2026-12-03T00:00:00Z", "1:2:2026-12-02T00:00:00Z", "2:1:2026-12-05T00:00:00Z");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM article_likes WHERE user_id = 1 AND article_id = 1")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(1);
            }
            try (var rows = sql.executeQuery("SELECT body, status FROM articles WHERE id = 2")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("body")).isEqualTo("숨긴 원문 보존");
                assertThat(rows.getString("status")).isEqualTo("HIDDEN");
            }
            assertThatThrownBy(() -> sql.executeQuery("SELECT COUNT(*) FROM bookmarks")).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.executeUpdate("INSERT INTO game_bookmarks (user_id, game_id, created_at) VALUES (1, 1, CURRENT_TIMESTAMP)"))
                .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.executeUpdate("INSERT INTO game_bookmarks (user_id, game_id, created_at) VALUES (9999, 1, CURRENT_TIMESTAMP)"))
                .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.executeUpdate("INSERT INTO game_bookmarks (user_id, game_id, created_at) VALUES (1, 9999, CURRENT_TIMESTAMP)"))
                .isInstanceOf(SQLException.class);

            sql.executeUpdate("DELETE FROM users WHERE id = 2");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM game_bookmarks WHERE user_id = 2")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isZero();
            }
            sql.executeUpdate("DELETE FROM articles WHERE id = 4");
            sql.executeUpdate("DELETE FROM games WHERE id = 2");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM game_bookmarks WHERE game_id = 2")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isZero();
            }
        }
        // 기존 V9를 포함한 적용 이력의 체크섬도 사람이 실행하는 테스트에서 확인한다.
        Flyway.configure().dataSource(url, "sa", "").target("14").load().validate();
    }
}
