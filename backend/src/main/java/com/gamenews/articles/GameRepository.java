package com.gamenews.articles;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GameRepository extends JpaRepository<Game, Long> {
    Optional<Game> findBySteamAppId(Long steamAppId);
    Optional<Game> findByIgdbId(Long igdbId);
    boolean existsByItadIdIgnoreCaseAndIdNot(String itadId, Long gameId);

    @Query("select g.id from Game g order by g.id")
    List<Long> findRegisteredIds();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Game g where g.id = :id")
    Optional<Game> findForUpdate(@Param("id") long id);
}
