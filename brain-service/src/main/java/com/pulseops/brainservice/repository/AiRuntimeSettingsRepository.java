package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.AiRuntimeSettingsEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiRuntimeSettingsRepository extends JpaRepository<AiRuntimeSettingsEntity, String> {
}
