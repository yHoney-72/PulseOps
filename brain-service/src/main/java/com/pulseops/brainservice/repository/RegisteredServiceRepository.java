package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RegisteredServiceRepository
        extends JpaRepository<RegisteredServiceEntity, String> {
}
