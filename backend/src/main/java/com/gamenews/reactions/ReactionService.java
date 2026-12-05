package com.gamenews.reactions;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.articles.ArticleService.GameView;
import com.gamenews.articles.ArticleService.SourceView;
import com.gamenews.auth.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReactionService {
    public enum Kind {
        LIKE("article_likes"), BOOKMARK("bookmarks");

        private final String table;
        Kind(String table) { this.table = table; }
    }

    public record State(long likeCount, boolean liked, boolean bookmarked) {}
    public record BookmarkView(long articleId, Instant createdAt, boolean available, String title, String excerpt,
                               String thumbnailUrl, GameView game, SourceView source, Instant publishedAt) {}
    public record BookmarkPage(List<BookmarkView> items, int page, int size, long totalElements, int totalPages) {}

    private final ArticleRepository articles;
    private final JdbcTemplate jdbc;

    public ReactionService(ArticleRepository articles, JdbcTemplate jdbc) {
        this.articles = articles;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public State get(long articleId, Long userId) {
        if (!articles.existsByIdAndStatus(articleId, Article.Status.PUBLISHED)) throw articleNotFound();
        return state(articleId, userId);
    }

    @Transactional
    public State change(long articleId, long userId, Kind kind, boolean add) {
        // 숨김 처리와 같은 기사 행을 먼저 잠가 상태 검사와 반응 변경을 함께 직렬화한다.
        var article = articles.findForModeration(articleId).orElseThrow(ReactionService::articleNotFound);
        if (add && article.getStatus() != Article.Status.PUBLISHED) throw articleNotFound();
        if (add) {
            if (!exists(kind, articleId, userId)) {
                jdbc.update("INSERT INTO " + kind.table + " (user_id, article_id, created_at) VALUES (?, ?, ?)",
                    userId, articleId, Timestamp.from(Instant.now()));
            }
        } else {
            jdbc.update("DELETE FROM " + kind.table + " WHERE user_id = ? AND article_id = ?", userId, articleId);
        }
        return state(articleId, userId);
    }

    @Transactional(readOnly = true)
    public BookmarkPage bookmarks(long userId, int page, int size) {
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM bookmarks WHERE user_id = ?", Long.class, userId);
        var items = jdbc.query("""
            SELECT b.article_id, b.created_at AS bookmarked_at,
                   a.status, a.title, a.excerpt, a.thumbnail_url, a.published_at,
                   g.id AS game_id, g.name AS game_name, g.steam_app_id,
                   s.code AS source_code, s.name AS source_name
            FROM bookmarks b
            JOIN articles a ON a.id = b.article_id
            LEFT JOIN games g ON g.id = a.game_id
            JOIN sources s ON s.id = a.source_id
            WHERE b.user_id = ?
            ORDER BY b.created_at DESC, b.id DESC
            LIMIT ? OFFSET ?
            """, (row, index) -> bookmark(row), userId, size, (long) page * size);
        int totalPages = (int) ((total + size - 1) / size);
        return new BookmarkPage(items, page, size, total, totalPages);
    }

    private BookmarkView bookmark(ResultSet row) throws SQLException {
        long articleId = row.getLong("article_id");
        Instant createdAt = row.getObject("bookmarked_at", OffsetDateTime.class).toInstant();
        if (!Article.Status.PUBLISHED.name().equals(row.getString("status"))) {
            return new BookmarkView(articleId, createdAt, false, null, null, null, null, null, null);
        }
        Long gameId = row.getObject("game_id", Long.class);
        var game = gameId == null ? null : new GameView(gameId, row.getString("game_name"), row.getLong("steam_app_id"));
        var source = new SourceView(row.getString("source_code"), row.getString("source_name"));
        return new BookmarkView(articleId, createdAt, true, row.getString("title"), row.getString("excerpt"),
            row.getString("thumbnail_url"), game, source, row.getObject("published_at", OffsetDateTime.class).toInstant());
    }

    private State state(long articleId, Long userId) {
        long count = jdbc.queryForObject("SELECT COUNT(*) FROM article_likes WHERE article_id = ?", Long.class, articleId);
        return new State(count, userId != null && exists(Kind.LIKE, articleId, userId),
            userId != null && exists(Kind.BOOKMARK, articleId, userId));
    }

    private boolean exists(Kind kind, long articleId, long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + kind.table + " WHERE user_id = ? AND article_id = ?",
            Long.class, userId, articleId) > 0;
    }

    private static ApiException articleNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 글입니다.");
    }
}
