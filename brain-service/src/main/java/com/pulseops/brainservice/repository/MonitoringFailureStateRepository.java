package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.MonitoringFailureStateEntity;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface MonitoringFailureStateRepository
        extends JpaRepository<MonitoringFailureStateEntity, String> {

    List<MonitoringFailureStateEntity> findByServiceName(String serviceName);

    @Modifying
    @Transactional
    @Query("delete from MonitoringFailureStateEntity m where m.stateKey in :stateKeys")
    void deleteAllByStateKeyIn(@Param("stateKeys") Collection<String> stateKeys);
}
