package com.gamenews.pricing;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GameStorePriceRepository extends JpaRepository<GameStorePrice, Long> {
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from GameStorePrice p where p.snapshot.id = :snapshotId")
    void deleteBySnapshotId(@Param("snapshotId") long snapshotId);
}
