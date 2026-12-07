package com.gamenews.igdb;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** 실제 PostgreSQL 검증은 별도이며, 이 테스트의 실행·판정은 개발자가 수행한다. */
class IgdbMigrationTest {
    @Test void V9게임과기사및외부번호를보존하며V10으로이관한다() throws Exception {
        String url = "jdbc:h2:mem:igdb-migration-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("9").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO sources(id,code,name) VALUES (1,'existing','기존 출처')");
            sql.executeUpdate("INSERT INTO games(id,name,steam_app_id,igdb_id,itad_id) VALUES (1,'기존 게임',570,2963,'기존-가격-번호')");
            sql.executeUpdate("INSERT INTO articles(source_id,game_id,external_key,title,body,excerpt,original_url,published_at,created_at,status,is_demo) "
                + "VALUES (1,1,'old-news','기존 제목','보존할 본문','보존할 발췌','https://example.com/news',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'HIDDEN',FALSE)");
        }
        Flyway.configure().dataSource(url, "sa", "").target("10").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            try (var game = sql.executeQuery("SELECT name,steam_app_id,igdb_id,itad_id,igdb_sync_status,igdb_synced_at FROM games WHERE id=1")) {
                assertThat(game.next()).isTrue();
                assertThat(game.getString("name")).isEqualTo("기존 게임");
                assertThat(game.getLong("steam_app_id")).isEqualTo(570);
                assertThat(game.getLong("igdb_id")).isEqualTo(2963);
                assertThat(game.getString("itad_id")).isEqualTo("기존-가격-번호");
                assertThat(game.getString("igdb_sync_status")).isEqualTo("PENDING");
                assertThat(game.getObject("igdb_synced_at")).isNull();
            }
            try (var article = sql.executeQuery("SELECT body,status,game_id FROM articles")) {
                assertThat(article.next()).isTrue();
                assertThat(article.getString("body")).isEqualTo("보존할 본문");
                assertThat(article.getString("status")).isEqualTo("HIDDEN");
                assertThat(article.getLong("game_id")).isEqualTo(1);
            }
            sql.executeUpdate("INSERT INTO games(id,name,steam_app_id) VALUES (2,'미연결 하나',730),(3,'미연결 둘',578080)");
            assertThatThrownBy(() -> sql.executeUpdate("UPDATE games SET igdb_id=2963 WHERE id=2")).isInstanceOf(SQLException.class);
            sql.executeUpdate("INSERT INTO companies(id,igdb_company_id,name,updated_at) VALUES (1,100,'공유 회사',CURRENT_TIMESTAMP)");
            sql.executeUpdate("INSERT INTO game_companies(game_id,company_id,developer,publisher) VALUES (1,1,TRUE,TRUE),(2,1,TRUE,FALSE)");
            assertThatThrownBy(() -> sql.executeUpdate("INSERT INTO game_companies(game_id,company_id) VALUES (1,1)")).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.executeUpdate("INSERT INTO game_companies(game_id,company_id) VALUES (99999,1)")).isInstanceOf(SQLException.class);
            sql.executeUpdate("DELETE FROM games WHERE id=2");
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM game_companies")) {
                assertThat(rows.next()).isTrue(); assertThat(rows.getInt(1)).isEqualTo(1);
            }
        }
    }
}
