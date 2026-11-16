package com.trackpro.controller;

import com.trackpro.repository.UserRepository;
import com.trackpro.security.AuthAbuseGuard;
import com.trackpro.security.ControlReauthTokens;
import com.trackpro.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Re-confirms the signed-in user's password before engine control. A wrong password is 403 (not 401),
 * so clients never mistake it for an expired session and retry; 401 means unauthenticated only.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class ReauthController {
    public record ReauthRequest(@NotBlank @Size(max=200) String password,@NotNull UUID deviceId,
                                @NotBlank @Pattern(regexp="IMMOBILISE|MOBILISE") String action){}
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final AuthAbuseGuard abuse;
    private final ControlReauthTokens tokens;
    public ReauthController(UserRepository users,PasswordEncoder passwords,AuthAbuseGuard abuse,ControlReauthTokens tokens){
        this.users=users;this.passwords=passwords;this.abuse=abuse;this.tokens=tokens;
    }

    @PostMapping("/reauth")
    public Map<String,Object> reauth(@Valid @RequestBody ReauthRequest request){
        UUID userId=CurrentUser.userId();
        var user=users.findById(userId).filter(found->found.isEnabled())
                .orElseThrow(()->new com.trackpro.exception.UnauthorizedException("Authentication required"));
        abuse.reauth(userId,user.getEmail());
        boolean valid;
        try{valid=passwords.matches(request.password(),user.getPasswordHash());}catch(IllegalArgumentException malformed){valid=false;}
        if(!valid){
            abuse.failedLogin(user.getEmail());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Password is incorrect");
        }
        abuse.successfulLogin(user.getEmail());
        return Map.of("token",tokens.issue(userId,request.deviceId(),request.action()),"expiresInSeconds",ControlReauthTokens.TTL.toSeconds());
    }
}
