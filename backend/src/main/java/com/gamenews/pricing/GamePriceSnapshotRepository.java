package com.gamenews.pricing;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GamePriceSnapshotRepository extends JpaRepository<GamePriceSnapshot, Long> {
    Optional<GamePriceSnapshot> findByGameIdAndCountryCode(Long gameId, String countryCode);
}
