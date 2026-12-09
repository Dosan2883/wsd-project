package com.gamenews.articles;

import com.gamenews.auth.ApiException;
import com.gamenews.common.SafeUrls;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import java.time.Instant;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** 수집 모듈이 사용하는 서버 내부 저장 경로. */
@Service
public class ArticleStore {
    public record Draft(@NotNull @Positive Long sourceId, @Positive Long gameId,
                        @NotBlank @Size(max = 128) String externalId,
                        @NotBlank @Size(max = 300) String title,
                        @NotBlank @Size(max = 100000) String body,
                        @NotBlank @Size(max = 2048) String originalUrl,
                        @NotNull Instant publishedAt,
                        @NotBlank @Size(max = 600) String excerpt,
                        @Size(max = 2048) String thumbnailUrl,
                        @Size(max = 200000) String bodyBbcode,
                        @NotNull Article.BodyFormat bodyFormat) {
        public Draft(Long sourceId, Long gameId, String externalId, String title, String body,
                     String originalUrl, Instant publishedAt, boolean ignoredDemo, String excerpt, String thumbnailUrl,
                     String bodyBbcode, Article.BodyFormat bodyFormat) {
            this(sourceId, gameId, externalId, title, body, originalUrl, publishedAt, excerpt, thumbnailUrl,
                bodyBbcode, bodyFormat);
        }
        public Draft(Long sourceId, Long gameId, String externalId, String title, String body,
                     String originalUrl, Instant publishedAt, boolean ignoredDemo, String excerpt, String thumbnailUrl) {
            this(sourceId, gameId, externalId, title, body, originalUrl, publishedAt, excerpt, thumbnailUrl,
                null, Article.BodyFormat.PLAIN);
        }
        public Draft(Long sourceId, Long gameId, String externalId, String title, String body,
                     String originalUrl, Instant publishedAt, boolean ignoredDemo) {
            this(sourceId, gameId, externalId, title, body, originalUrl, publishedAt, TextExcerpt.of(body), null,
                null, Article.BodyFormat.PLAIN);
        }
    }
    public record Stored(Long id, boolean created) {}

    private final ArticleRepository articles;
    private final SourceRepository sources;
    private final GameRepository games;
    private final Validator validator;

    public ArticleStore(ArticleRepository articles, SourceRepository sources, GameRepository games, Validator validator) {
        this.articles = articles;
        this.sources = sources;
        this.games = games;
        this.validator = validator;
    }

    public Stored store(Draft draft) {
        if (draft == null || !validator.validate(draft).isEmpty()) {
            throw invalid();
        }
        if ((draft.bodyFormat() == Article.BodyFormat.STEAM_BBCODE) != (draft.bodyBbcode() != null)
            || (draft.bodyBbcode() != null && draft.bodyBbcode().isBlank())) {
            throw invalid();
        }
        if (SafeUrls.httpOrHttps(draft.originalUrl(), 2048) == null) throw invalid();
        if (draft.thumbnailUrl() != null && SafeUrls.https(draft.thumbnailUrl(), 2048) == null) throw invalid();
        var existing = articles.findBySourceIdAndExternalId(draft.sourceId(), draft.externalId());
        if (existing.isPresent()) return duplicate(existing.get(), draft);
        var source = sources.findById(draft.sourceId()).orElseThrow(ArticleStore::invalid);
        var game = draft.gameId() == null ? null : games.findById(draft.gameId()).orElseThrow(ArticleStore::invalid);
        try {
            return new Stored(articles.saveAndFlush(new Article(source, game, draft)).getId(), true);
        } catch (DataIntegrityViolationException error) {
            // 저장 트랜잭션이 끝난 뒤 다시 읽어 동시 수집의 유일 제약 충돌을 처리한다.
            var winner = articles.findBySourceIdAndExternalId(draft.sourceId(), draft.externalId());
            if (winner.isPresent()) return duplicate(winner.get(), draft);
            throw error;
        }
    }

    private Stored duplicate(Article existing, Draft draft) {
        if (existing.getBodyBbcode() == null && draft.bodyBbcode() != null) {
            // 분리되어 조회한 엔티티를 merge하지 않고 BBCode 두 열만 원자적으로 채운다.
            // 재수집 중 변경된 숨김·분류·본문과 이미 채워진 BBCode를 덮어쓰지 않는다.
            articles.backfillBbcodeIfMissing(existing.getId(), draft.bodyBbcode(), Article.BodyFormat.STEAM_BBCODE);
        }
        return new Stored(existing.getId(), false);
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ARTICLE", "글의 제목·본문·출처·게임·원문 주소를 확인해 주세요.");
    }
}
