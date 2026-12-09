package com.gamenews.pricing;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GamePriceSnapshotRepository extends JpaRepository<GamePriceSnapshot, Long> {
    @Query("select s from GamePriceSnapshot s where s.game.id = :gameId and s.countryCode = :countryCode")
    Optional<GamePriceSnapshot> findByGameIdAndCountryCode(@Param("gameId") Long gameId, @Param("countryCode") String countryCode);

    @Query("select s from GamePriceSnapshot s where s.game.id in :gameIds and s.countryCode = :countryCode")
    List<GamePriceSnapshot> findByGameIdInAndCountryCode(@Param("gameIds") Collection<Long> gameIds, @Param("countryCode") String countryCode);
}
