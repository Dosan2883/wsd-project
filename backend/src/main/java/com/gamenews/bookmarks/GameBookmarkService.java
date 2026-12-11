package com.gamenews.bookmarks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.GameRepository;
import com.gamenews.articles.GameMetadataFormatter;
import com.gamenews.auth.ApiException;
import com.gamenews.pricing.ItadPriceService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameBookmarkService {
    public record State(long gameId, boolean bookmarked) {}
    public record BookmarkView(long gameId, String name, String englishName, long steamAppId, String coverUrl, List<String> genres,
                               LocalDate releaseDate, long publishedArticleCount, ItadPriceService.PriceView price,
                               Instant bookmarkedAt) {}
    public record BookmarkPage(List<BookmarkView> items, int page, int size, long totalElements, int totalPages) {}

    private record SavedGame(long id, String name, String englishName, long steamAppId, String coverUrl, List<String> genres,
                             LocalDate releaseDate, long articleCount, Instant bookmarkedAt) {
        BookmarkView view(ItadPriceService.PriceView price) {
            return new BookmarkView(id, name, englishName, steamAppId, coverUrl, genres, releaseDate, articleCount, price, bookmarkedAt);
        }
    }

    private final GameRepository games;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ItadPriceService prices;
    private final ObjectMapper json;
    private final TransactionTemplate insertTransaction;

    public GameBookmarkService(GameRepository games, JdbcTemplate jdbc, ItadPriceService prices, ObjectMapper json,
                               PlatformTransactionManager transactionManager) {
        this.games = games;
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        this.prices = prices;
        this.json = json;
        this.insertTransaction = new TransactionTemplate(transactionManager);
        this.insertTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional
    public State change(long gameId, long userId, boolean add) {
        games.findById(gameId).orElseThrow(GameBookmarkService::gameNotFound);
        if (add) {
            try {
                insertTransaction.executeWithoutResult(status -> jdbc.update(
                    "INSERT INTO game_bookmarks (user_id, game_id, created_at) VALUES (?, ?, ?)",
                    userId, gameId, Timestamp.from(Instant.now())));
            } catch (DuplicateKeyException ignored) {
                // 이미 저장된 즐겨찾기는 성공으로 처리한다. 별도 트랜잭션으로 두어 PostgreSQL의
                // unique violation이 요청 전체 트랜잭션을 rollback-only로 만들지 않게 한다.
            }
        } else {
            jdbc.update("DELETE FROM game_bookmarks WHERE user_id = ? AND game_id = ?", userId, gameId);
        }
        return new State(gameId, add);
    }

    @Transactional(readOnly = true)
    public boolean isBookmarked(long gameId, Long userId) {
        return userId != null && jdbc.queryForObject(
            "SELECT COUNT(*) FROM game_bookmarks WHERE user_id = ? AND game_id = ?", Long.class, userId, gameId) > 0;
    }

    @Transactional(readOnly = true)
    public Set<Long> bookmarkedGameIds(Long userId, Collection<Long> gameIds) {
        if (userId == null || gameIds.isEmpty()) return Set.of();
        return Set.copyOf(namedJdbc.queryForList("""
            SELECT game_id FROM game_bookmarks
            WHERE user_id = :userId AND game_id IN (:gameIds)
            """, Map.of("userId", userId, "gameIds", gameIds), Long.class));
    }

    @Transactional(readOnly = true)
    public BookmarkPage bookmarks(long userId, int page, int size, String country) {
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM game_bookmarks WHERE user_id = ?", Long.class, userId);
        var saved = jdbc.query("""
            SELECT g.id, g.name, g.english_name, g.steam_app_id, g.cover_image_id, g.header_image_url, g.genres, g.release_date,
                   b.created_at AS bookmarked_at,
                   (SELECT COUNT(*) FROM articles a WHERE a.game_id = g.id AND a.status = 'PUBLISHED') AS article_count
            FROM game_bookmarks b
            JOIN games g ON g.id = b.game_id
            WHERE b.user_id = ?
            ORDER BY b.created_at DESC, b.id DESC
            LIMIT ? OFFSET ?
            """, (row, index) -> savedGame(row), userId, size, (long) page * size);
        // 외부 API를 호출하지 않고, 현재 페이지의 가격 캐시를 한 번에 읽는다.
        var priceViews = prices.readBatch(saved.stream().map(SavedGame::id).toList(), country);
        var items = saved.stream().map(game -> game.view(priceViews.get(game.id()))).toList();
        return new BookmarkPage(items, page, size, total, (int) ((total + size - 1) / size));
    }

    private SavedGame savedGame(ResultSet row) throws SQLException {
        return new SavedGame(row.getLong("id"), row.getString("name"), row.getString("english_name"), row.getLong("steam_app_id"),
            GameMetadataFormatter.coverUrl(row.getString("cover_image_id"), row.getString("header_image_url")),
            GameMetadataFormatter.names(json, row.getString("genres")), row.getObject("release_date", LocalDate.class), row.getLong("article_count"),
            row.getObject("bookmarked_at", OffsetDateTime.class).toInstant());
    }

    private static ApiException gameNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "게임을 찾을 수 없습니다.");
    }
}
