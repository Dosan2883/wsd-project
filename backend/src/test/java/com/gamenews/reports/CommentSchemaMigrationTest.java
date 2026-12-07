package com.gamenews.reports;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class CommentSchemaMigrationTest {
    @Test void 기존뉴스신고와관리이력은댓글스키마로이관해도보존된다() throws Exception {
        String url = "jdbc:h2:mem:comment-migration-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("6").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO users(id,email,password_hash,role,status,created_at) VALUES (1,'reader@example.invalid','hash','USER','ACTIVE',CURRENT_TIMESTAMP),(2,'admin@example.invalid','hash','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
            sql.executeUpdate("INSERT INTO sources(id,code,name) VALUES (1,'legacy','기존 출처')");
            sql.executeUpdate("INSERT INTO articles(id,source_id,external_key,title,body,excerpt,original_url,published_at,created_at,status) VALUES (1,1,'legacy','기존 기사','본문','발췌','https://example.com',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'PUBLISHED')");
            sql.executeUpdate("INSERT INTO reports(id,reporter_id,target_type,target_id,article_id,reason_code,target_snapshot,status,created_at,resolved_by,resolved_at,resolution_note) VALUES (11,1,'ARTICLE',1,1,'OTHER','{\"title\":\"신고 당시 제목\"}','DISMISSED',CURRENT_TIMESTAMP,2,CURRENT_TIMESTAMP,'기각 사유')");
            sql.executeUpdate("INSERT INTO moderation_actions(id,report_id,actor_id,target_type,target_id,action,reason,before_state,after_state,created_at) VALUES (21,11,2,'ARTICLE',1,'DISMISS','기각 사유','{\"reportStatus\":\"OPEN\"}','{\"reportStatus\":\"DISMISSED\"}',CURRENT_TIMESTAMP)");
        }
        Flyway.configure().dataSource(url, "sa", "").target("7").load().migrate();
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement();
             var saved = sql.executeQuery("SELECT r.id,r.target_snapshot,a.id,a.action,a.before_state,a.after_state FROM reports r JOIN moderation_actions a ON a.report_id=r.id")) {
            assertThat(saved.next()).isTrue();
            assertThat(saved.getLong(1)).isEqualTo(11);
            assertThat(saved.getString(2)).isEqualTo("{\"title\":\"신고 당시 제목\"}");
            assertThat(saved.getLong(3)).isEqualTo(21);
            assertThat(saved.getString(4)).isEqualTo("DISMISS");
            assertThat(saved.getString(5)).contains("OPEN");
            assertThat(saved.getString(6)).contains("DISMISSED");
        }
    }
}
