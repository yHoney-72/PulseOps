package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RegisteredServiceInstanceRepository
        extends JpaRepository<RegisteredServiceInstanceEntity, String> {

    List<RegisteredServiceInstanceEntity> findAllByServiceNameOrderByLastHeartbeatAtDesc(
            String serviceName);

    List<RegisteredServiceInstanceEntity>
            findAllByServiceNameAndHostIpAndPortOrderByLastHeartbeatAtDesc(
                    String serviceName, String hostIp, int port);

    List<RegisteredServiceInstanceEntity> findAllByLastHeartbeatAtAfterAndStatusNot(
            Instant cutoff, String status);
}
