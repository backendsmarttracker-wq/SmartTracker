package com.trackpro.repository;

import com.trackpro.model.TelemetryAlertJob;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TelemetryAlertJobRepository extends JpaRepository<TelemetryAlertJob, UUID> {}
