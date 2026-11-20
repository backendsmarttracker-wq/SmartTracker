package com.trackpro.controller;

import com.trackpro.dto.user.UserMeResponse;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.TrackProUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserRepository userRepository;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.service.WorkspaceAccessService access;

    public UserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public record ProfileUpdate(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 120) String displayName) {}

    @org.springframework.web.bind.annotation.PutMapping("/me")
    @jakarta.transaction.Transactional
    public UserMeResponse update(@AuthenticationPrincipal TrackProUserPrincipal principal,
            @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody ProfileUpdate request) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        user.setDisplayName(request.displayName().trim());
        userRepository.save(user);
        return me(principal);
    }

    @GetMapping("/me")
    public UserMeResponse me(@AuthenticationPrincipal TrackProUserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        UserEntity user = userRepository.findById(principal.userId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        return new UserMeResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getAvatarUrl(),
                principal.roles(),
                user.getCreatedAt(),
                access==null?java.util.Map.of():access.snapshot(user.getId()).map(com.trackpro.service.WorkspaceAccessService.Snapshot::moduleAccess).orElse(java.util.Map.of()),
                user.getOrganisation()!=null&&user.getOrganisation().isDemo()
        );
    }
}
