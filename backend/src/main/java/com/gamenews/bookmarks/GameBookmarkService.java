package com.gamenews.bookmarks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.GameRepository;
import com.gamenews.auth.ApiException;
import com.gamenews.ingestion.SteamContent;
import com.gamenews.pricing.ItadPriceService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameBookmarkService {
    public record State(long gameId, boolean bookmarked) {}
    public record BookmarkView(long gameId, String name, long steamAppId, String coverUrl, List<String> genres,
                               LocalDate releaseDate, long publishedArticleCount, ItadPriceService.PriceView price,
                               Instant bookmarkedAt) {}
    public record BookmarkPage(List<BookmarkView> items, int page, int size, long totalElements, int totalPages) {}

    private record SavedGame(long id, String name, long steamAppId, String coverUrl, List<String> genres,
                             LocalDate releaseDate, long articleCount, Instant bookmarkedAt) {
        BookmarkView view(ItadPriceService.PriceView price) {
            return new BookmarkView(id, name, steamAppId, coverUrl, genres, releaseDate, articleCount, price, bookmarkedAt);
        }
    }

    private final GameRepository games;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ItadPriceService prices;
    private final ObjectMapper json;

    public GameBookmarkService(GameRepository games, JdbcTemplate jdbc, ItadPriceService prices, ObjectMapper json) {
        this.games = games;
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
        this.prices = prices;
        this.json = json;
    }

    @Transactional
    public State change(long gameId, long userId, boolean add) {
        // 존재하는 게임 행을 잠가 동일 게임의 동시 추가·해제를 직렬화한다.
        // 조회 후 삽입하는 경로에서도 UNIQUE 충돌로 트랜잭션이 실패하지 않는다.
        games.findForUpdate(gameId).orElseThrow(GameBookmarkService::gameNotFound);
        if (add) {
            if (!isBookmarked(gameId, userId)) {
                jdbc.update("INSERT INTO game_bookmarks (user_id, game_id, created_at) VALUES (?, ?, ?)",
                    userId, gameId, Timestamp.from(Instant.now()));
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
            SELECT g.id, g.name, g.steam_app_id, g.cover_image_id, g.header_image_url, g.genres, g.release_date,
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
        String coverId = row.getString("cover_image_id");
        String cover = coverId != null && coverId.matches("[A-Za-z0-9_-]{1,120}")
            ? "https://images.igdb.com/igdb/image/upload/t_cover_big/" + coverId + ".jpg"
            : SteamContent.safeImage(row.getString("header_image_url"));
        return new SavedGame(row.getLong("id"), row.getString("name"), row.getLong("steam_app_id"), cover,
            names(row.getString("genres")), row.getObject("release_date", LocalDate.class), row.getLong("article_count"),
            row.getObject("bookmarked_at", OffsetDateTime.class).toInstant());
    }

    private List<String> names(String stored) {
        if (stored == null) return List.of();
        try {
            var node = json.readTree(stored);
            if (node == null || !node.isArray()) return List.of();
            var result = new ArrayList<String>();
            for (var item : node) if (item.isTextual() && !item.asText().isBlank()) result.add(item.asText());
            return List.copyOf(result);
        } catch (java.io.IOException error) { return List.of(); }
    }

    private static ApiException gameNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "게임을 찾을 수 없습니다.");
    }
}
