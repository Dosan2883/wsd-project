package com.gamenews.comments;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "comments")
public class Comment {
    public enum Status { ACTIVE, DELETED, HIDDEN }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "article_id", nullable = false, updatable = false)
    private Long articleId;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Column(nullable = false, length = 1000)
    private String body;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status;
    @Version
    private long version;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Comment() {}

    Comment(long articleId, long userId, String body) {
        this.articleId = articleId;
        this.userId = userId;
        this.body = body;
        this.status = Status.ACTIVE;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public Long getId() { return id; }
    public Long articleId() { return articleId; }
    public Long userId() { return userId; }
    public String getBody() { return body; }
    public Status getStatus() { return status; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    void edit(String body) {
        this.body = body;
        updatedAt = Instant.now();
    }

    void delete() {
        status = Status.DELETED;
        updatedAt = Instant.now();
    }

    public void hide() {
        status = Status.HIDDEN;
        updatedAt = Instant.now();
    }

    public void restore() {
        status = Status.ACTIVE;
        updatedAt = Instant.now();
    }
}
