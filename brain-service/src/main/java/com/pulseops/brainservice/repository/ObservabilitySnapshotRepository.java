package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.ObservabilitySnapshotEntity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ObservabilitySnapshotRepository
        extends JpaRepository<ObservabilitySnapshotEntity, Long> {

    @Query("""
            select snapshot from ObservabilitySnapshotEntity snapshot
            where (:serviceName is null or snapshot.serviceName = :serviceName)
              and (:instanceId is null or snapshot.instanceId = :instanceId)
              and snapshot.collectedAt >= :fromTime
              and snapshot.collectedAt <= :toTime
            order by snapshot.collectedAt desc
            """)
    List<ObservabilitySnapshotEntity> search(
            @Param("serviceName") String serviceName,
            @Param("instanceId") String instanceId,
            @Param("fromTime") Instant fromTime,
            @Param("toTime") Instant toTime,
            Pageable pageable);

    @Modifying
    @Transactional
    @Query("delete from ObservabilitySnapshotEntity snapshot where snapshot.collectedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
