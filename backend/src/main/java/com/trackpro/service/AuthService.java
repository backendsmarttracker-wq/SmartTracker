package com.trackpro.service;

import com.trackpro.config.TrackProSecurityProperties;
import com.trackpro.dto.auth.AuthResponse;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.model.RefreshTokenEntity;
import com.trackpro.repository.RefreshTokenRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.JwtService;
import com.trackpro.security.TokenHasher;
import com.trackpro.security.TrackProUserPrincipal;
import org.springframework.transaction.annotation.Transactional;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TrackProSecurityProperties props;
    private final SecureRandom secureRandom = new SecureRandom();
    private final String dummyPasswordHash;
    private final com.trackpro.security.AuditTrail audit;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            TrackProSecurityProperties props,
            com.trackpro.security.AuditTrail audit
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.dummyPasswordHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
        this.jwtService = jwtService;
        this.props = props;
        this.audit = audit;
    }

    @Transactional
    public AuthResponse login(String email, String password, Instant now) {
        var found = userRepository.findByEmailIgnoreCase(email);
        boolean valid;
        try{valid=passwordEncoder.matches(password,found.map(com.trackpro.model.UserEntity::getPasswordHash).orElse(dummyPasswordHash));}
        catch(IllegalArgumentException malformed){valid=false;}
        if (!valid || found.isEmpty() || !found.get().isEnabled()) {
            audit.authentication(com.trackpro.security.AuditTrail.Event.LOGIN_FAILED,found.map(com.trackpro.model.UserEntity::getId).orElse(null));
            throw new UnauthorizedException("Invalid credentials");
        }
        var user=found.get();

        var roles = user.getRoles().stream().map(r -> r.getName().name()).toList();
        var principal = new TrackProUserPrincipal(user.getId(), user.getEmail(), user.getPasswordHash(), user.isEnabled(), roles);

        var accessToken = jwtService.createAccessToken(principal, now);
        var refresh = issueRefreshToken(user.getId(), now);
        audit.authentication(com.trackpro.security.AuditTrail.Event.LOGIN_ACCEPTED,user.getId());

        return new AuthResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                roles,
                accessToken,
                jwtService.accessTokenExpiresAt(now),
                refresh.rawToken(),
                refresh.expiresAt()
        );
    }

    @Transactional(noRollbackFor = com.trackpro.exception.RefreshTokenReuseException.class)
    public AuthResponse refresh(String refreshTokenRaw, Instant now) {
        String tokenHash = TokenHasher.sha256Hex(refreshTokenRaw);
        var userId = refreshTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));
        // Serialise each account across application instances, before locking its token.
        var user = userRepository.findForAuthenticationUpdate(userId)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));
        var token = refreshTokenRepository.findForRefresh(tokenHash)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));
        if (!user.isEnabled()) {
            throw new UnauthorizedException("User disabled");
        }

        if (token.getRevokedAt() != null) {
            refreshTokenRepository.revokeFamily(token.getFamilyId(), now);
            // Existing REST and socket version checks invalidate already-issued access credentials.
            user.setTokenVersion(Math.addExact(user.getTokenVersion(), 1));
            userRepository.save(user);
            audit.authentication(com.trackpro.security.AuditTrail.Event.REFRESH_REUSED,user.getId());
            throw new com.trackpro.exception.RefreshTokenReuseException();
        }
        if (!token.isActiveAt(now)) throw new UnauthorizedException("Refresh token expired or revoked");
        IssuedRefreshToken refresh = rotateRefreshToken(token, now);
        var roles = user.getRoles().stream().map(r -> r.getName().name()).toList();
        var principal = new TrackProUserPrincipal(user.getId(), user.getEmail(), user.getPasswordHash(), user.isEnabled(), roles);
        var accessToken = jwtService.createAccessToken(principal, now);

        return new AuthResponse(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                roles,
                accessToken,
                jwtService.accessTokenExpiresAt(now),
                refresh.rawToken(),
                refresh.expiresAt()
        );
    }

    @Transactional
    public void logout(String refreshTokenRaw, Instant now) {
        String tokenHash = TokenHasher.sha256Hex(refreshTokenRaw);
        refreshTokenRepository.findUserIdByTokenHash(tokenHash).ifPresent(userId -> {
            var user = userRepository.findForAuthenticationUpdate(userId).orElseThrow();
            refreshTokenRepository.findForRefresh(tokenHash).ifPresent(rt -> {
                refreshTokenRepository.revokeFamily(rt.getFamilyId(), now);
                user.setTokenVersion(Math.addExact(user.getTokenVersion(), 1));
                userRepository.save(user);
                audit.authentication(com.trackpro.security.AuditTrail.Event.LOGOUT,user.getId());
            });
        });
    }

    private IssuedRefreshToken issueRefreshToken(java.util.UUID userId, Instant now) {
        var user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("User not found"));
        String raw = generateRefreshToken();
        String hash = TokenHasher.sha256Hex(raw);
        Instant expiresAt = now.plus(props.refreshTokenTtl());

        RefreshTokenEntity entity = new RefreshTokenEntity();
        entity.setUser(user);
        entity.setTokenHash(hash);
        entity.setFamilyId(java.util.UUID.randomUUID());
        entity.setExpiresAt(expiresAt);
        refreshTokenRepository.save(entity);

        return new IssuedRefreshToken(raw, expiresAt);
    }

    private IssuedRefreshToken rotateRefreshToken(RefreshTokenEntity current, Instant now) {
        String newRaw = generateRefreshToken();
        String newHash = TokenHasher.sha256Hex(newRaw);
        Instant expiresAt = now.plus(props.refreshTokenTtl());

        current.setRevokedAt(now);
        current.setReplacedByTokenHash(newHash);
        refreshTokenRepository.save(current);

        RefreshTokenEntity next = new RefreshTokenEntity();
        next.setUser(current.getUser());
        next.setTokenHash(newHash);
        next.setFamilyId(current.getFamilyId());
        next.setExpiresAt(expiresAt);
        refreshTokenRepository.save(next);

        return new IssuedRefreshToken(newRaw, expiresAt);
    }

    private String generateRefreshToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record IssuedRefreshToken(String rawToken, Instant expiresAt) {
    }

}
