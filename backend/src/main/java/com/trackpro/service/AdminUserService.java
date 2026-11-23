package com.trackpro.service;

import com.trackpro.dto.admin.AdminCreateUserRequest;
import com.trackpro.dto.admin.AdminUserDto;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.RoleEntity;
import com.trackpro.model.RoleName;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.RefreshTokenRepository;
import com.trackpro.repository.RoleRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.security.PlatformRoles;
import jakarta.transaction.Transactional;
import java.util.LinkedHashSet;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AdminUserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final OrganisationRepository orgRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminUserService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            OrganisationRepository orgRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.orgRepository = orgRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public Page<AdminUserDto> list(Pageable pageable) {
        return list(pageable,"");
    }
    public Page<AdminUserDto> list(Pageable pageable,String search){
        if(pageable.isUnpaged()||pageable.getPageSize()>200||pageable.getOffset()>1000000||search.length()>200)throw new BadRequestException("Choose a bounded user page and search");
        for(var order:pageable.getSort())if(!java.util.Set.of("id","displayName","email","enabled","createdAt").contains(order.getProperty()))throw new BadRequestException("Unsupported user sort");
        String escaped=search.strip().toLowerCase(java.util.Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_");
        var stable=org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(),pageable.getPageSize(),pageable.getSort().and(org.springframework.data.domain.Sort.by("id")));
        return userRepository.platformDirectory(escaped.isEmpty()?"":"%"+escaped+"%",stable).map(AdminUserService::toDto);
    }

    public AdminUserDto get(UUID id) {
        return toDto(userRepository.findById(id).orElseThrow(() -> new NotFoundException("User not found")));
    }

    @Transactional
    public AdminUserDto create(AdminCreateUserRequest req) {
        if (userRepository.existsByEmailIgnoreCase(req.email())) {
            throw new BadRequestException("Email already registered");
        }
        RoleName roleName;
        try {
            roleName = RoleName.valueOf(req.role().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Unknown role: " + req.role());
        }
        if(roleName==RoleName.SUPER_ADMIN)throw new BadRequestException("The protected root owner is provisioned only by the one-time owner command");
        boolean platformRole=roleName==RoleName.PLATFORM_ADMIN||roleName==RoleName.PLATFORM_SUPER_ADMIN;
        if(platformRole&&req.organisationId()!=null)throw new BadRequestException("Platform administrators are separate from fleet accounts");
        if(!platformRole&&req.organisationId()==null)throw new BadRequestException("Choose an explicit tenant account");
        if(req.password()==null||req.password().codePointCount(0,req.password().length())<15||req.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
            throw new BadRequestException("Password must have at least 15 characters and at most 72 UTF-8 bytes");
        RoleEntity role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new BadRequestException("Role not seeded: " + roleName));

        UserEntity user = new UserEntity();
        user.setEmail(req.email());
        user.setDisplayName(req.displayName());
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setEnabled(true);
        user.setRoles(new LinkedHashSet<>());
        user.getRoles().add(role);

        if (req.organisationId() != null) {
            var org = orgRepository.lockById(req.organisationId())
                    .orElseThrow(() -> new NotFoundException("Organisation not found"));
            checkUserCapacity(org);
            user.setOrganisation(org);
        }

        return toDto(userRepository.save(user));
    }

    @Transactional
    public AdminUserDto setEnabled(UUID id, boolean enabled) {
        UserEntity user = userRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if(!enabled)protectRoot(user);
        if(PlatformRoles.isProtected(user))requireProtectedRoot("Only the protected root owner can manage a protected account");
        if(enabled&&!user.isEnabled()&&user.getOrganisation()!=null){var org=orgRepository.lockById(user.getOrganisation().getId()).orElseThrow(()->new NotFoundException("Account not found"));checkUserCapacity(org);}
        if(!enabled&&PlatformRoles.isPlatformSuper(user))requireProtectedRoot("Only the protected root owner can disable a platform super administrator");
        user.setEnabled(enabled);
        if (!enabled) {
            user.setTokenVersion(Math.addExact(user.getTokenVersion(),1));
            refreshTokenRepository.revokeAllForUser(id, java.time.Instant.now());
        }
        return toDto(userRepository.save(user));
    }

    @Transactional
    public void delete(UUID id) {
        UserEntity user = userRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
        protectRoot(user);
        if(PlatformRoles.isPlatformSuper(user))requireProtectedRoot("Only the protected root owner can delete a platform super administrator");
        userRepository.delete(user);
    }

    private void checkUserCapacity(com.trackpro.model.OrganisationEntity org){
        if(org.getTrialExpiresAt()!=null&&!org.getTrialExpiresAt().isAfter(java.time.Instant.now()))throw new BadRequestException("This account’s live trial has expired");
        if(org.getUserLimit()!=null&&userRepository.countByOrganisationIdAndEnabledTrue(org.getId())>=org.getUserLimit())throw new BadRequestException("Account user limit reached. Disable a user before adding another.");
    }

    private static void requireProtectedRoot(String message){
        if(!CurrentUser.isProtectedRoot())throw new org.springframework.security.access.AccessDeniedException(message);
    }

    private static void protectRoot(UserEntity user){
        if(user.getRoles().stream().anyMatch(role->role.getName()==RoleName.SUPER_ADMIN))throw new BadRequestException("The protected root owner cannot be disabled or deleted through account administration");
    }

    static AdminUserDto toDto(UserEntity u) {
        var org = u.getOrganisation();
        return new AdminUserDto(
                u.getId(),
                u.getEmail(),
                u.getDisplayName(),
                u.getRoles().stream().map(r -> r.getName().name()).toList(),
                u.isEnabled(),
                org != null ? org.getId() : null,
                org != null ? org.getName() : null,
                u.getCreatedAt(),
                u.getAccessProfileId()
        );
    }
}
