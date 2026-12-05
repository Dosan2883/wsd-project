package com.gamenews.comments;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.auth.ApiException;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CommentService {
    public record View(long id, Long authorId, String body, Comment.Status status, boolean mine, long version,
                       Instant createdAt, Instant updatedAt) {
        static View from(Comment comment, Long viewer) {
            boolean active = comment.getStatus() == Comment.Status.ACTIVE;
            return new View(comment.getId(), active ? comment.getUserId() : null, active ? comment.getBody() : null,
                comment.getStatus(), active && comment.getUserId().equals(viewer), comment.getVersion(), comment.getCreatedAt(), comment.getUpdatedAt());
        }
    }
    public record Results(List<View> items, int page, int size, long totalElements, int totalPages) {}

    private final ArticleRepository articles;
    private final CommentRepository comments;

    public CommentService(ArticleRepository articles, CommentRepository comments) {
        this.articles = articles;
        this.comments = comments;
    }

    @Transactional(readOnly = true)
    public Results list(long articleId, Long viewer, int page, int size) {
        if (!articles.existsByIdAndStatus(articleId, Article.Status.PUBLISHED)) throw articleNotFound();
        var result = comments.findByArticleId(articleId, PageRequest.of(page, size,
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        return new Results(result.map(comment -> View.from(comment, viewer)).getContent(), page, size,
            result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public View create(long articleId, long userId, String body) {
        lockPublishedArticle(articleId);
        return View.from(comments.saveAndFlush(new Comment(articleId, userId, body.strip())), userId);
    }

    @Transactional
    public View edit(long id, long userId, String body, Long version) {
        var comment = editable(id, userId, version);
        comment.edit(body.strip());
        return View.from(comments.saveAndFlush(comment), userId);
    }

    @Transactional
    public void delete(long id, long userId, Long version) { editable(id, userId, version).delete(); }

    private Comment editable(long id, long userId, Long version) {
        long articleId = comments.findArticleId(id).orElseThrow(CommentService::notFound);
        lockPublishedArticle(articleId);
        var comment = comments.findForModeration(id).orElseThrow(CommentService::notFound);
        if (comment.getUserId() != userId) {
            throw new ApiException(HttpStatus.FORBIDDEN, "COMMENT_NOT_OWNED", "본인 댓글만 수정하거나 삭제할 수 있습니다.");
        }
        if (comment.getStatus() != Comment.Status.ACTIVE || (version != null && comment.getVersion() != version)) {
            throw new ApiException(HttpStatus.CONFLICT, "STATE_CONFLICT", "댓글 상태가 변경되었습니다. 새로고침 후 확인해 주세요.");
        }
        return comment;
    }

    private void lockPublishedArticle(long articleId) {
        var article = articles.findForModeration(articleId).orElseThrow(CommentService::articleNotFound);
        if (article.getStatus() != Article.Status.PUBLISHED) throw articleNotFound();
    }

    private static ApiException articleNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 글입니다.");
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "댓글을 찾을 수 없습니다.");
    }
}
