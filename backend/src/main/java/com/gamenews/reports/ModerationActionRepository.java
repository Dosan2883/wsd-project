package com.gamenews.reports;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

interface ModerationActionRepository extends JpaRepository<ModerationAction, Long> {
    Optional<ModerationAction> findFirstByTargetTypeAndTargetIdAndActionOrderByIdDesc(
        Report.TargetType targetType, long targetId, ModerationAction.Kind action);
}
