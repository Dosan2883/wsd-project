package com.gamenews.articles;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ArticleRepository extends JpaRepository<Article, Long> {
    Optional<Article> findBySourceIdAndExternalId(Long sourceId, String externalId);

    @EntityGraph(attributePaths = {"source", "game"})
    Optional<Article> findByIdAndStatus(Long id, Article.Status status);

    boolean existsByIdAndStatus(long id, Article.Status status);
    long countByStatus(Article.Status status);
    long countByGameIdAndStatus(Long gameId, Article.Status status);

    @Query("select min(a.publishedAt) from Article a where a.game.id = :gameId")
    Optional<Instant> findOldestPublishedAtByGameId(@Param("gameId") long gameId);

    @Query("select count(a) from Article a where a.status = :status and a.game.steamAppId = :steamAppId")
    long countByStatusAndSteamAppId(@Param("status") Article.Status status, @Param("steamAppId") long steamAppId);

    @Query("select distinct g.id from Article a join a.game g where a.status = :status order by g.id")
    List<Long> findGameIdsByArticleStatus(@Param("status") Article.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Article a where a.id = :id")
    Optional<Article> findForModeration(@Param("id") long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
        update Article a set a.bodyBbcode = :bodyBbcode, a.bodyFormat = :bodyFormat, a.version = a.version + 1
        where a.id = :id and a.bodyBbcode is null
        """)
    int backfillBbcodeIfMissing(@Param("id") long id, @Param("bodyBbcode") String bodyBbcode,
                               @Param("bodyFormat") Article.BodyFormat bodyFormat);

    @Query("""
        select a from Article a where a.source.id = :sourceId and a.id > :afterId
          and (locate('[', a.body) > 0 or locate('[', a.excerpt) > 0
            or locate(:escapedClose, a.body) > 0 or locate(:escapedClose, a.excerpt) > 0
            or locate('{STEAM_CLAN_', upper(a.body)) > 0 or locate('{STEAM_CLAN_', upper(a.excerpt)) > 0)
        order by a.id
        """)
    List<Article> findSteamContentCandidates(@Param("sourceId") long sourceId, @Param("afterId") long afterId,
                                             @Param("escapedClose") String escapedClose, Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
        update Article a set a.body = :body, a.excerpt = :excerpt, a.thumbnailUrl = :thumbnailUrl, a.version = a.version + 1
        where a.id = :id and a.version = :version
        """)
    int updateCleanedContent(@Param("id") long id, @Param("version") long version, @Param("body") String body,
                             @Param("excerpt") String excerpt, @Param("thumbnailUrl") String thumbnailUrl);

    @EntityGraph(attributePaths = {"source", "game"})
    @Query("""
        select a from Article a left join a.game g
        where a.status = :status
          and (:gameId is null or g.id = :gameId)
          and (:steamAppId is null or g.steamAppId = :steamAppId)
          and lower(a.title) like :pattern escape '!'
        """)
    Page<Article> findPublicPage(@Param("status") Article.Status status, @Param("gameId") Long gameId,
                                @Param("steamAppId") Long steamAppId,
                                @Param("pattern") String pattern, Pageable pageable);

    @EntityGraph(attributePaths = {"source", "game"})
    @Query("""
        select a from Article a join a.game g
        where a.status = :status
          and (:gameId is null or g.id = :gameId)
          and (:steamAppId is null or g.steamAppId = :steamAppId)
          and lower(a.title) like :pattern escape '!'
          and exists (select b.id from GameBookmark b where b.userId = :userId and b.gameId = g.id)
        """)
    Page<Article> findBookmarkedPublicPage(@Param("status") Article.Status status, @Param("gameId") Long gameId,
                                          @Param("steamAppId") Long steamAppId, @Param("pattern") String pattern,
                                          @Param("userId") long userId, Pageable pageable);

    interface GameArticleCount {
        Long getGameId();
        long getArticleCount();
    }

    @Query("""
        select a.game.id as gameId, count(a) as articleCount from Article a
        where a.status = :status and a.game.id in :gameIds group by a.game.id
        """)
    List<GameArticleCount> countPublishedByGameIdIn(@Param("gameIds") Collection<Long> gameIds,
                                                   @Param("status") Article.Status status);
}
