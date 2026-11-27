package com.trackpro.trip;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.TripEntity;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.TripRepository;
import com.trackpro.scorecard.DriverScoreService;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripDetectionService {

    private static final Logger log = LoggerFactory.getLogger(TripDetectionService.class);
    private static final double MOVING_THRESHOLD_KMH = TripSegmentation.MOVING_KPH;
    private static final Duration STATIONARY_TIMEOUT = TripSegmentation.STOP;

    private final TripRepository tripRepository;
    private final DriverScoreService driverScoreService;

    public TripDetectionService(TripRepository tripRepository, DriverScoreService driverScoreService) {
        this.tripRepository = tripRepository;
        this.driverScoreService = driverScoreService;
    }

    @Transactional
    public void processTelemetry(DeviceFrame frame, DeviceEntity device) {
        Optional<TripEntity> active = tripRepository
                .findFirstByDeviceIdAndStatusOrderByStartedAtDesc(device.getId(), "IN_PROGRESS");

        boolean moving = frame.speedKph() != null && frame.speedKph() > MOVING_THRESHOLD_KMH;
        boolean ignitionOn = frame.ignition() != null && frame.ignition();
        // Many trackers report ignition only in heartbeats, so movement with unknown ignition still starts a trip.
        boolean ignitionNotOff = !Boolean.FALSE.equals(frame.ignition());
        Instant observed=frame.eventTime()==null?Instant.now():frame.eventTime();

        if (active.isEmpty()) {
            if (ignitionNotOff && moving) {
                startTrip(device, frame);
            }
            return;
        }

        TripEntity trip = active.get();
        if(trip.getLastLocationAt()!=null&&observed.isBefore(trip.getLastLocationAt()))return;
        trip.setLastLocationAt(observed);
        if(moving)trip.setStationarySince(null);
        if(moving)trip.setLastMovingAt(observed);
        else if((Boolean.FALSE.equals(frame.ignition())||frame.speedKph()!=null&&frame.ignition()==null)&&trip.getStationarySince()==null)trip.setStationarySince(observed);
        if(!moving&&frame.speedKph()!=null&&trip.getStationarySince()==null)trip.setStationarySince(observed);
        if(trip.getStationarySince()!=null&&frame.speedKph()!=null&&Duration.between(trip.getStationarySince(),observed).compareTo(STATIONARY_TIMEOUT)>=0)finalizeTrip(trip,trip.getLastMovingAt()==null?trip.getStationarySince():trip.getLastMovingAt());
        else tripRepository.save(trip);
    }

    private void startTrip(DeviceEntity device, DeviceFrame frame) {
        UserEntity driver = device.getOwner();
        if(driver!=null&&(!driver.isEnabled()||driver.getRoles().stream().noneMatch(role->role.getName()==com.trackpro.model.RoleName.DRIVER)
                ||driver.getOrganisation()==null||device.getOrganisation()==null||!driver.getOrganisation().getId().equals(device.getOrganisation().getId())))driver=null;
        TripEntity trip = new TripEntity();
        trip.setDriver(driver);
        trip.setDevice(device);
        trip.setStartedAt(frame.eventTime() != null ? frame.eventTime() : Instant.now());
        trip.setLastLocationAt(trip.getStartedAt());
        trip.setLastMovingAt(trip.getStartedAt());
        trip.setStatus("IN_PROGRESS");
        tripRepository.save(trip);
    }

    private void finalizeTrip(TripEntity trip,Instant endedAt) {
        if(!"IN_PROGRESS".equals(trip.getStatus()))return;
        trip.setEndedAt(endedAt.isBefore(trip.getStartedAt())?trip.getStartedAt():endedAt);trip.setStatus("COMPLETED");trip.setStationarySince(null);tripRepository.save(trip);
        if(trip.getDriver()!=null)com.trackpro.service.CommittedEffects.run(()->driverScoreService.finalizeTripScore(trip.getId()));
    }

    @Transactional
    public void forceFinalize(UUID tripId) {
        tripRepository.findLockedById(tripId).ifPresent(trip->finalizeTrip(trip,Instant.now()));
    }
    @Transactional public void closeIfStale(UUID tripId,Instant inactiveBefore,Instant stationaryBefore){
        tripRepository.findLockedById(tripId).ifPresent(trip->{
            if(!"IN_PROGRESS".equals(trip.getStatus()))return;
            if(trip.getStationarySince()!=null&&!trip.getStationarySince().isAfter(stationaryBefore))finalizeTrip(trip,trip.getLastMovingAt()==null?trip.getStationarySince():trip.getLastMovingAt());
            else if(trip.getLastLocationAt()!=null&&trip.getLastLocationAt().isBefore(inactiveBefore))finalizeTrip(trip,trip.getLastLocationAt());
        });
    }
}
