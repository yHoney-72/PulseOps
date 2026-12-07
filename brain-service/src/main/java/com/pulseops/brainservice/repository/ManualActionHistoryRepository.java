package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.ManualActionHistoryEntity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ManualActionHistoryRepository extends JpaRepository<ManualActionHistoryEntity, Long> {

    @Query("""
            select action from ManualActionHistoryEntity action
            where (:target is null or action.target = :target)
            order by action.occurredAt desc
            """)
    List<ManualActionHistoryEntity> latest(
            @Param("target") String target, Pageable pageable);

    @Modifying
    @Transactional
    @Query("delete from ManualActionHistoryEntity action where action.occurredAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
