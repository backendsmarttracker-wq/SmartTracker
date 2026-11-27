package com.trackpro.scorecard.scheduler;

import com.trackpro.model.TripEntity;
import com.trackpro.repository.TripRepository;
import com.trackpro.scorecard.DriverScoreService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OrphanedTripCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrphanedTripCleanupScheduler.class);
    private static final Duration ORPHAN_TIMEOUT = Duration.ofHours(2);

    private final TripRepository tripRepository;
    private final com.trackpro.trip.TripDetectionService tripDetection;

    public OrphanedTripCleanupScheduler(TripRepository tripRepository, com.trackpro.trip.TripDetectionService tripDetection) {
        this.tripRepository = tripRepository;
        this.tripDetection = tripDetection;
    }

    @Scheduled(fixedRate = 60000)
    public void cleanupOrphanedTrips() {
        Instant cutoff = Instant.now().minus(ORPHAN_TIMEOUT);
        Instant stationary=Instant.now().minus(com.trackpro.trip.TripSegmentation.STOP);
        List<TripEntity> orphaned = tripRepository.closureCandidates(cutoff,stationary,org.springframework.data.domain.PageRequest.of(0,200));
        for (TripEntity trip : orphaned) {
            log.info("Force-finalising orphaned trip {} (last location at {})", trip.getId(), trip.getLastLocationAt());
            tripDetection.closeIfStale(trip.getId(),cutoff,stationary);
        }
    }
}
