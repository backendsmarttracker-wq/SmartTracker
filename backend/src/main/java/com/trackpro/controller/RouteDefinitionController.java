package com.trackpro.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.RouteDefinitionEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.RouteDefinitionRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/routes")
public class RouteDefinitionController {
    private static final UUID NO_ORG = UUID.fromString("00000000-0000-0000-0000-000000000000");
    private final RouteDefinitionRepository routeRepository;
    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    public RouteDefinitionController(RouteDefinitionRepository routeRepository, DeviceRepository deviceRepository, UserRepository userRepository, ObjectMapper objectMapper) {
        this.routeRepository = routeRepository;
        this.deviceRepository = deviceRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<RouteDto> list() {
        UserContext context = context();
        return routeRepository.findAccessible(context.userId(), context.effectiveOrgId()).stream().map(RouteDefinitionController::toDto).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RouteDto create(@RequestBody SaveRouteRequest request) throws JsonProcessingException {
        UserContext context = context();
        RouteDefinitionEntity route = new RouteDefinitionEntity();
        route.setCreatedBy(context.user());
        route.setOrganisation(context.user().getOrganisation());
        apply(route, request, context);
        return toDto(routeRepository.save(route));
    }

    @PutMapping("/{id}")
    public RouteDto update(@PathVariable UUID id, @RequestBody SaveRouteRequest request) throws JsonProcessingException {
        UserContext context = context();
        RouteDefinitionEntity route = routeRepository.findAccessibleById(id, context.userId(), context.effectiveOrgId())
                .orElseThrow(() -> new NotFoundException("Route not found"));
        apply(route, request, context);
        route.setUpdatedAt(Instant.now());
        return toDto(routeRepository.save(route));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void delete(@PathVariable UUID id) {
        UserContext context = context();
        RouteDefinitionEntity route = routeRepository.findAccessibleById(id, context.userId(), context.effectiveOrgId())
                .orElseThrow(() -> new NotFoundException("Route not found"));
        routeRepository.delete(route);
    }

    private void apply(RouteDefinitionEntity route, SaveRouteRequest request, UserContext context) throws JsonProcessingException {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > 120) throw new BadRequestException("Route name is required and must be under 120 characters");
        if (request.points() == null || request.points().size() < 2 || request.points().size() > 500) {
            throw new BadRequestException("A route requires between 2 and 500 points");
        }
        request.points().forEach(RouteDefinitionController::validatePoint);

        route.setName(name);
        route.setDescription(trim(request.description(), 2000));
        route.setStartName(trim(request.startName(), 160));
        route.setEndName(trim(request.endName(), 160));
        route.setActive(request.active() == null || request.active());
        PointDto first = request.points().get(0);
        PointDto last = request.points().get(request.points().size() - 1);
        route.setStartLat(first.latitude());
        route.setStartLng(first.longitude());
        route.setEndLat(last.latitude());
        route.setEndLng(last.longitude());
        route.setDistanceM(routeDistance(request.points()));
        route.setGeometryJson(objectMapper.writeValueAsString(Map.of(
                "type", "LineString",
                "coordinates", request.points().stream().map(point -> List.of(point.longitude(), point.latitude())).toList()
        )));

        if (request.deviceId() == null) {
            route.setDevice(null);
        } else {
            route.setDevice(deviceRepository.findByIdAndOwnerOrOrganisation(request.deviceId(), context.userId(), context.effectiveOrgId())
                    .orElseThrow(() -> new NotFoundException("Device not found")));
        }
    }

    private UserContext context() {
        UUID userId = CurrentUser.userId();
        var user = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        UUID effectiveOrgId = user.getOrganisation() == null ? NO_ORG : user.getOrganisation().getId();
        return new UserContext(userId, effectiveOrgId, user);
    }

    private static void validatePoint(PointDto point) {
        if (point == null || point.latitude() == null || point.longitude() == null
                || !Double.isFinite(point.latitude()) || !Double.isFinite(point.longitude())
                || point.latitude() < -90 || point.latitude() > 90
                || point.longitude() < -180 || point.longitude() > 180) {
            throw new BadRequestException("Route contains an invalid coordinate");
        }
    }

    private static double routeDistance(List<PointDto> points) {
        double total = 0;
        for (int i = 1; i < points.size(); i++) {
            PointDto a = points.get(i - 1);
            PointDto b = points.get(i);
            double lat1 = Math.toRadians(a.latitude());
            double lat2 = Math.toRadians(b.latitude());
            double dLat = lat2 - lat1;
            double dLng = Math.toRadians(b.longitude() - a.longitude());
            double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
            total += 2 * 6371000d * Math.asin(Math.sqrt(h));
        }
        return total;
    }

    private static String trim(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static RouteDto toDto(RouteDefinitionEntity route) {
        return new RouteDto(route.getId(), route.getName(), route.getDescription(), route.getStartName(), route.getEndName(), route.getStartLat(), route.getStartLng(), route.getEndLat(), route.getEndLng(), route.getGeometryJson(), route.getDistanceM(), route.isActive(), route.getDevice() == null ? null : route.getDevice().getId(), route.getDevice() == null ? null : route.getDevice().getName(), route.getCreatedAt(), route.getUpdatedAt());
    }

    private record UserContext(UUID userId, UUID effectiveOrgId, com.trackpro.model.UserEntity user) {}
    public record PointDto(Double latitude, Double longitude) {}
    public record SaveRouteRequest(String name, String description, String startName, String endName, UUID deviceId, Boolean active, List<PointDto> points) {}
    public record RouteDto(UUID id, String name, String description, String startName, String endName, Double startLat, Double startLng, Double endLat, Double endLng, String geometryJson, Double distanceM, boolean active, UUID deviceId, String deviceName, Instant createdAt, Instant updatedAt) {}
}
