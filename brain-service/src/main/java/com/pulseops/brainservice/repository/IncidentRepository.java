package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.IncidentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface IncidentRepository extends JpaRepository<IncidentEntity, Long> {
    Optional<IncidentEntity> findByIncidentId(String incidentId);
    boolean existsByIncidentId(String incidentId);
    List<IncidentEntity> findByStatus(String status);
    List<IncidentEntity> findAllByOrderByTriggeredAtDesc();
    List<IncidentEntity> findByStatusIgnoreCase(String status);
    @Query("select i from IncidentEntity i where upper(i.status) in :statuses")
    List<IncidentEntity> findByStatusInIgnoreCase(@Param("statuses") Collection<String> statuses);

    @Query("select i from IncidentEntity i where i.triggeredAt > :cutoff and upper(i.status) in :statuses")
    List<IncidentEntity> findByTriggeredAtAfterAndStatusIn(
            @Param("cutoff") Instant cutoff,
            @Param("statuses") Collection<String> statuses);
    List<IncidentEntity> findByServiceNameOrderByTriggeredAtDesc(String serviceName);
    List<IncidentEntity> findByServiceName(String serviceName);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<IncidentEntity> findByIncidentIdAndAwaitingApprovalTrue(String incidentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from IncidentEntity i where i.incidentId = :incidentId")
    Optional<IncidentEntity> findForUpdateByIncidentId(@Param("incidentId") String incidentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from IncidentEntity i where i.serviceName = :serviceName")
    List<IncidentEntity> findForUpdateByServiceName(@Param("serviceName") String serviceName);

    @Query("""
            select i from IncidentEntity i
            where (:status is null or upper(i.status) = :status)
              and (:serviceName is null or lower(i.serviceName) = :serviceName)
              and (:instanceId is null or i.instanceId = :instanceId)
            order by i.triggeredAt desc
            """)
    List<IncidentEntity> findLifecycleIncidents(
            @Param("status") String status,
            @Param("serviceName") String serviceName,
            @Param("instanceId") String instanceId);
}