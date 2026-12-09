package com.gamenews.reactions;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.auth.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReactionService {
    public record State(long likeCount, boolean liked) {}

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
    public State change(long articleId, long userId, boolean add) {
        // 숨김 처리와 같은 기사 행을 먼저 잠가 상태 검사와 좋아요 변경을 함께 직렬화한다.
        var article = articles.findForModeration(articleId).orElseThrow(ReactionService::articleNotFound);
        if (add && article.getStatus() != Article.Status.PUBLISHED) throw articleNotFound();
        if (add) {
            if (!exists(articleId, userId)) {
                jdbc.update("INSERT INTO article_likes (user_id, article_id, created_at) VALUES (?, ?, ?)",
                    userId, articleId, Timestamp.from(Instant.now()));
            }
        } else {
            jdbc.update("DELETE FROM article_likes WHERE user_id = ? AND article_id = ?", userId, articleId);
        }
        return state(articleId, userId);
    }

    private State state(long articleId, Long userId) {
        long count = jdbc.queryForObject("SELECT COUNT(*) FROM article_likes WHERE article_id = ?", Long.class, articleId);
        return new State(count, userId != null && exists(articleId, userId));
    }

    private boolean exists(long articleId, long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM article_likes WHERE user_id = ? AND article_id = ?",
            Long.class, userId, articleId) > 0;
    }

    private static ApiException articleNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 글입니다.");
    }
}
