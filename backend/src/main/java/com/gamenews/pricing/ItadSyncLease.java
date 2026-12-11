package com.gamenews.pricing;

import com.gamenews.common.Limits;
import com.gamenews.common.api.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ItadSyncLease {
    private final JdbcTemplate jdbc;

    ItadSyncLease(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    boolean acquire(String owner) {
        Instant now = Instant.now();
        return jdbc.update("""
            UPDATE itad_sync_lease
            SET owner = ?, lease_until = ?
            WHERE id = 1 AND (owner IS NULL OR lease_until <= CURRENT_TIMESTAMP)
            """, owner, Timestamp.from(now.plusSeconds(Limits.SYNC_LEASE_SECONDS))) == 1;
    }

    void renew(String owner) {
        Instant now = Instant.now();
        if (jdbc.update("""
            UPDATE itad_sync_lease
            SET lease_until = ?
            WHERE id = 1 AND owner = ? AND lease_until > CURRENT_TIMESTAMP
            """, Timestamp.from(now.plusSeconds(Limits.SYNC_LEASE_SECONDS)), owner) != 1) {
            throw new LeaseLostException();
        }
    }

    void release(String owner) {
        jdbc.update("UPDATE itad_sync_lease SET owner = NULL, lease_until = NULL WHERE id = 1 AND owner = ?", owner);
    }

    static class LeaseLostException extends ApiException {
        LeaseLostException() {
            super(HttpStatus.CONFLICT, "ITAD_SYNC_LEASE_LOST", "가격 동기화 실행권이 만료되었습니다. 잠시 후 다시 시도해 주세요.");
        }
    }
}
