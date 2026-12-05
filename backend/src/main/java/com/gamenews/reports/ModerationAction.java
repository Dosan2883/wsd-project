package com.gamenews.reports;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "moderation_actions")
public class ModerationAction {
    public enum Kind { HIDE_ARTICLE, RECLASSIFY_ARTICLE, HIDE_COMMENT, SUSPEND_USER, DISMISS, RESTORE_ARTICLE, RESTORE_COMMENT, RESTORE_USER }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;
    @Column(name = "report_id")
    Long reportId;
    @Column(name = "previous_action_id")
    Long previousActionId;
    @Column(name = "actor_id", nullable = false)
    Long actorId;
    @Enumerated(EnumType.STRING) @Column(name = "target_type", nullable = false)
    Report.TargetType targetType;
    @Column(name = "target_id", nullable = false)
    Long targetId;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    Kind action;
    @Column(nullable = false, length = 1000)
    String reason;
    @Column(name = "before_state", nullable = false, columnDefinition = "text")
    String beforeState;
    @Column(name = "after_state", nullable = false, columnDefinition = "text")
    String afterState;
    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    protected ModerationAction() {}

    ModerationAction(Report report, long actorId, Kind action, String reason, String before, String after, Instant at) {
        this.reportId = report.id;
        this.actorId = actorId;
        this.targetType = report.targetType;
        this.targetId = report.targetId;
        this.action = action;
        this.reason = reason;
        this.beforeState = before;
        this.afterState = after;
        this.createdAt = at;
    }

    ModerationAction(Report.TargetType targetType, long targetId, Long reportId, Long previousActionId,
                     long actorId, Kind action, String reason, String before, String after, Instant at) {
        this.targetType = targetType;
        this.targetId = targetId;
        this.reportId = reportId;
        this.previousActionId = previousActionId;
        this.actorId = actorId;
        this.action = action;
        this.reason = reason;
        this.beforeState = before;
        this.afterState = after;
        this.createdAt = at;
    }
}
