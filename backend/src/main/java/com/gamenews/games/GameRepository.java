package com.gamenews.games;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface GameRepository extends JpaRepository<Game, Long> {
    interface GameListItem {
        Long getId();
        String getName();
        Long getSteamAppId();
        String getEnglishName();
    }

    List<GameListItem> findAllProjectedByOrderByNameAsc();
    Optional<Game> findBySteamAppId(Long steamAppId);
    Optional<Game> findByIgdbId(Long igdbId);
    boolean existsByItadIdIgnoreCaseAndIdNot(String itadId, Long gameId);

    @Query("select g.id from Game g order by g.id")
    List<Long> findRegisteredIds();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Game g where g.id = :id")
    Optional<Game> findForUpdate(@Param("id") long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
        update Game g set g.archiveCursorEpoch = :cursor, g.archiveCheckedAt = :checkedAt, g.archiveExhausted = false
        where g.id = :id and (g.archiveCursorEpoch is null or g.archiveCursorEpoch > :cursor)
        """)
    void advanceArchiveCursor(@Param("id") long id, @Param("cursor") long cursor, @Param("checkedAt") Instant checkedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
        update Game g set g.archiveExhausted = true, g.archiveCheckedAt = :checkedAt
        where g.id = :id and (g.archiveCursorEpoch is null or g.archiveCursorEpoch >= :cursor)
        """)
    void exhaustArchive(@Param("id") long id, @Param("cursor") long cursor, @Param("checkedAt") Instant checkedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
        update Game g set g.name = :name
        where g.id = :id and (g.name is null or trim(g.name) = '' or g.name = :placeholder)
        """)
    int replacePlaceholderName(@Param("id") long id, @Param("placeholder") String placeholder, @Param("name") String name);

    @Query(value = """
        SELECT g.* FROM games g
        WHERE (LOWER(g.name) LIKE :pattern ESCAPE '!' OR LOWER(COALESCE(g.english_name, '')) LIKE :pattern ESCAPE '!')
          AND (:genrePattern = '' OR LOWER(g.genres) LIKE :genrePattern ESCAPE '!')
          AND (:onSale = FALSE OR (:pricesEnabled = TRUE AND EXISTS (
              SELECT 1 FROM game_price_snapshots p WHERE p.game_id = g.id
                AND p.country_code = :country AND p.status = 'AVAILABLE'
                AND p.discount_percent > 0 AND p.fetched_at > :oldestPriceAt)))
        ORDER BY CASE WHEN :ordering = 'name_asc' THEN LOWER(g.name) END ASC,
                 CASE WHEN :ordering = 'release_desc' THEN g.release_date END DESC NULLS LAST,
                 CASE WHEN :ordering = 'news_desc' THEN (
                     SELECT COUNT(*) FROM articles a WHERE a.game_id = g.id AND a.status = 'PUBLISHED') END DESC,
                 g.id ASC
        """, countQuery = """
        SELECT COUNT(*) FROM games g
        WHERE (LOWER(g.name) LIKE :pattern ESCAPE '!' OR LOWER(COALESCE(g.english_name, '')) LIKE :pattern ESCAPE '!')
          AND (:genrePattern = '' OR LOWER(g.genres) LIKE :genrePattern ESCAPE '!')
          AND (:onSale = FALSE OR (:pricesEnabled = TRUE AND EXISTS (
              SELECT 1 FROM game_price_snapshots p WHERE p.game_id = g.id
                AND p.country_code = :country AND p.status = 'AVAILABLE'
                AND p.discount_percent > 0 AND p.fetched_at > :oldestPriceAt)))
        """, nativeQuery = true)
    Page<Game> findCatalogPage(@Param("pattern") String pattern, @Param("genrePattern") String genrePattern,
                               @Param("onSale") boolean onSale, @Param("country") String country,
                               @Param("pricesEnabled") boolean pricesEnabled, @Param("oldestPriceAt") Instant oldestPriceAt,
                               @Param("ordering") String ordering, Pageable pageable);
}
