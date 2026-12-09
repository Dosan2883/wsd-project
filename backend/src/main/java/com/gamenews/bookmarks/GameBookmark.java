package com.gamenews.bookmarks;

import jakarta.persistence.*;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/** 관심 게임 뉴스의 EXISTS 조회에 사용하는 읽기 전용 매핑. 변경은 서비스에서 직렬화한다. */
@Entity
@Immutable
@Table(name = "game_bookmarks")
public class GameBookmark {
    @Id
    private Long id;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "game_id", nullable = false)
    private Long gameId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected GameBookmark() {}
}
