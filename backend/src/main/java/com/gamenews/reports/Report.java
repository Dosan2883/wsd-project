package com.gamenews.reports;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "reports")
public class Report {
    public enum TargetType { ARTICLE, COMMENT, USER }
    public enum Reason { WRONG_GAME, INAPPROPRIATE, SPAM, OTHER }
    public enum Status { OPEN, RESOLVED, DISMISSED }
    record Reference(TargetType type, long id, long articleId, Long commentId, Long reportedUserId, Long evidenceCommentId) {}

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(name = "reporter_id", nullable = false, updatable = false)
    Long reporterId;
    @Enumerated(EnumType.STRING) @Column(name = "target_type", nullable = false, updatable = false)
    TargetType targetType;
    @Column(name = "target_id", nullable = false, updatable = false)
    Long targetId;
    @Column(name = "article_id", nullable = false, updatable = false)
    Long articleId;
    @Column(name = "comment_id", updatable = false)
    Long commentId;
    @Column(name = "reported_user_id", updatable = false)
    Long reportedUserId;
    @Column(name = "evidence_comment_id", updatable = false)
    Long evidenceCommentId;
    @Enumerated(EnumType.STRING) @Column(name = "reason_code", nullable = false, updatable = false)
    Reason reasonCode;
    @Column(length = 1000, updatable = false)
    String description;
    @Column(name = "target_snapshot", columnDefinition = "text", nullable = false, updatable = false)
    String targetSnapshot;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    Status status;
    @Version
    long version;
    @Column(name = "resolved_by")
    Long resolvedBy;
    @Column(name = "resolved_at")
    Instant resolvedAt;
    @Column(name = "resolution_note", length = 1000)
    String resolutionNote;
    @Column(name = "created_at", nullable = false, updatable = false)
    Instant createdAt;

    protected Report() {}

    Report(long reporterId, Reference target, Reason reason, String description, String snapshot) {
        this.reporterId = reporterId;
        this.targetType = target.type();
        this.targetId = target.id();
        this.articleId = target.articleId();
        this.commentId = target.commentId();
        this.reportedUserId = target.reportedUserId();
        this.evidenceCommentId = target.evidenceCommentId();
        this.reasonCode = reason;
        this.description = description;
        this.targetSnapshot = snapshot;
        this.status = Status.OPEN;
        this.createdAt = Instant.now();
    }

    void close(Status status, long actorId, Instant at, String note) {
        this.status = status;
        this.resolvedBy = actorId;
        this.resolvedAt = at;
        this.resolutionNote = note;
    }
}
