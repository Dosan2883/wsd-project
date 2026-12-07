package com.gamenews.igdb;

import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface GameCompanyRepository extends JpaRepository<GameCompany, Long> {
    @EntityGraph(attributePaths = "company")
    List<GameCompany> findByGameIdOrderByIdAsc(Long gameId);

    @Modifying(flushAutomatically = true)
    @Query("delete from GameCompany gc where gc.game.id = :gameId")
    void deleteForGame(@Param("gameId") Long gameId);
}
