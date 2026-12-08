package com.gamenews.ingestion;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import java.util.Objects;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
class SteamArticleRepair {
    private static final PageRequest BATCH = PageRequest.of(0, 50);

    private final ArticleRepository articles;
    private final SteamContent content;

    SteamArticleRepair(ArticleRepository articles, SteamContent content) {
        this.articles = articles;
        this.content = content;
    }

    int reclean(long sourceId, Runnable renew) {
        int failures = 0;
        long afterId = 0;
        while (true) {
            renew.run();
            var candidates = articles.findSteamContentCandidates(sourceId, afterId, "\\]", BATCH);
            if (candidates.isEmpty()) return failures;
            for (var article : candidates) {
                try {
                    if (!recleanOne(article)) failures++;
                } catch (RuntimeException error) {
                    failures++;
                }
            }
            afterId = candidates.getLast().getId();
        }
    }

    private boolean recleanOne(Article article) {
        // 상태나 분류의 버전이 바뀌면 현재 행 기준으로 한 번 더 시도한다.
        for (int attempt = 0; attempt < 2; attempt++) {
            if (article == null || (!content.hasLegacyMarkup(article.getBody()) && !content.hasLegacyMarkup(article.getExcerpt()))) {
                return true;
            }
            var cleaned = content.reclean(article.getBody());
            String thumbnail = SteamContent.safeImage(article.getThumbnailUrl());
            if (thumbnail == null) thumbnail = cleaned.thumbnailUrl();
            if (cleaned.body().equals(article.getBody()) && cleaned.excerpt().equals(article.getExcerpt())
                && Objects.equals(thumbnail, article.getThumbnailUrl())) return true;
            if (articles.updateCleanedContent(article.getId(), article.getVersion(), cleaned.body(), cleaned.excerpt(), thumbnail) == 1) {
                return true;
            }
            article = articles.findById(article.getId()).orElse(null);
        }
        return false;
    }
}
