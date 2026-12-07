package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.IncidentEventEntity;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface IncidentEventRepository extends JpaRepository<IncidentEventEntity, Long> {
    List<IncidentEventEntity> findByIncidentIncidentIdOrderByOccurredAtAsc(String incidentId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("""
            delete from IncidentEventEntity event
            where event.incident.id in (
                select incident.id from IncidentEntity incident
                where upper(incident.status) = 'RESOLVED'
            )
            """)
    int deleteEventsForResolvedIncidents();
}
