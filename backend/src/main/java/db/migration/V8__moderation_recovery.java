package db.migration;

import java.sql.Connection;
import java.util.ArrayList;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** H2와 PostgreSQL이 자동 생성한 유일 제약 이름을 찾아 기존 이력을 보존하며 확장한다. */
public class V8__moderation_recovery extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        var constraints = new ArrayList<String>();
        try (var query = connection.prepareStatement("""
            SELECT DISTINCT tc.constraint_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kc
              ON tc.constraint_schema = kc.constraint_schema AND tc.constraint_name = kc.constraint_name
            WHERE LOWER(tc.table_name) = 'moderation_actions'
              AND tc.constraint_type = 'UNIQUE' AND LOWER(kc.column_name) = 'report_id'
              AND tc.table_schema = ?
            """)) {
            query.setString(1, connection.getSchema());
            try (var rows = query.executeQuery()) { while (rows.next()) constraints.add(rows.getString(1)); }
        }
        try (var sql = connection.createStatement()) {
            for (String name : constraints) {
                sql.execute("ALTER TABLE moderation_actions DROP CONSTRAINT \"" + name.replace("\"", "\"\"") + "\"");
            }
            sql.execute("ALTER TABLE moderation_actions ALTER COLUMN report_id DROP NOT NULL");
            sql.execute("ALTER TABLE moderation_actions ADD COLUMN previous_action_id BIGINT REFERENCES moderation_actions(id)");
            sql.execute("ALTER TABLE moderation_actions DROP CONSTRAINT ck_moderation_kind");
            sql.execute("""
                ALTER TABLE moderation_actions ADD CONSTRAINT ck_moderation_kind CHECK (
                    action IN ('HIDE_ARTICLE', 'RECLASSIFY_ARTICLE', 'HIDE_COMMENT', 'SUSPEND_USER', 'DISMISS',
                               'RESTORE_ARTICLE', 'RESTORE_COMMENT', 'RESTORE_USER')
                )
                """);
            sql.execute("CREATE INDEX ix_moderation_target_id ON moderation_actions (target_type, target_id, id DESC)");
        }
    }
}
