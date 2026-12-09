package com.gamenews.articles;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** 실행 없이 작성한 V14→V15 데이터 보존 회귀 시나리오다. */
class ArticleBbcodeMigrationTest {
    @Test void 기존기사본문과숨김분류를보존하고서식의기본값을평문으로설정한다() throws Exception {
        String url = "jdbc:h2:mem:article-bbcode-v15-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("14").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO games (id,name,steam_app_id) VALUES (1,'보존 게임',570)");
            sql.executeUpdate("INSERT INTO sources (id,code,name) VALUES (1,'bbcode-migration','보존 출처')");
            sql.executeUpdate("""
                INSERT INTO articles (id,source_id,game_id,external_key,title,body,excerpt,original_url,published_at,created_at,status)
                VALUES (1,1,1,'original','원래 제목','원래 평문','원래 발췌','https://example.com/original',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'HIDDEN')
                """);
        }
        Flyway.configure().dataSource(url, "sa", "").target("15").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            try (var row = sql.executeQuery("SELECT title,body,excerpt,status,game_id,body_bbcode,body_format FROM articles WHERE id = 1")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("title")).isEqualTo("원래 제목");
                assertThat(row.getString("body")).isEqualTo("원래 평문");
                assertThat(row.getString("excerpt")).isEqualTo("원래 발췌");
                assertThat(row.getString("status")).isEqualTo("HIDDEN");
                assertThat(row.getLong("game_id")).isEqualTo(1);
                assertThat(row.getString("body_bbcode")).isNull();
                assertThat(row.getString("body_format")).isEqualTo("PLAIN");
            }
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE articles SET body_format = 'HTML' WHERE id = 1")).isInstanceOf(SQLException.class);
            sql.executeUpdate("UPDATE articles SET body_bbcode = '[b]새 서식[/b]', body_format = 'STEAM_BBCODE' WHERE id = 1");
        }
        Flyway.configure().dataSource(url, "sa", "").target("15").load().validate();
    }
}
