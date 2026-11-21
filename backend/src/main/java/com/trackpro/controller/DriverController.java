package com.trackpro.controller;

import com.trackpro.model.UserEntity;
import com.trackpro.model.RoleName;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/drivers")
public class DriverController {

    private final UserRepository userRepository;
    private final com.trackpro.security.DeviceScope scopes;

    public DriverController(UserRepository userRepository, com.trackpro.security.DeviceScope scopes) {
        this.userRepository = userRepository;
        this.scopes = scopes;
    }

    @GetMapping
    public Page<DriverDto> list(@PageableDefault(size = 50) Pageable pageable,
            @RequestParam(required=false) java.util.List<UUID> organisationId,@RequestParam(defaultValue="")String search) {
        if(pageable.isPaged()&&(pageable.getPageSize()>200||pageable.getOffset()>1000000))throw new com.trackpro.exception.BadRequestException("Choose at most 200 drivers per page");
        if(search.length()>200)throw new com.trackpro.exception.BadRequestException("Search at most 200 characters");
        var scope=scopes.resolve(organisationId);
        if(!scope.global()&&scope.accounts().isEmpty())return Page.empty(pageable);
        String needle=search.trim().toLowerCase(java.util.Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_");
        return userRepository.driverDirectory(RoleName.DRIVER,scope.global(),scope.accounts().isEmpty()?java.util.Set.of(new UUID(0,0)):scope.accounts(),"%"+needle+"%",pageable).map(DriverController::toDto);
    }

    private static DriverDto toDto(UserEntity u) {
        return new DriverDto(
                u.getId(),
                u.getDisplayName(),
                u.getEmail(),
                u.getScoreTotal(),
                u.getScoreBand(),
                u.getTotalTripsScored(),
                u.getLastScoredAt(),
                u.getCreatedAt(),
                u.getOrganisation()==null?null:u.getOrganisation().getId(),
                u.getOrganisation()==null?null:u.getOrganisation().getName(),u.isEnabled()
        );
    }

    public record DriverDto(
            UUID id,
            String displayName,
            String email,
            BigDecimal scoreTotal,
            String scoreBand,
            Integer totalTripsScored,
            Instant lastScoredAt,
            Instant createdAt,UUID organisationId,String organisationName,boolean enabled) {}
}
