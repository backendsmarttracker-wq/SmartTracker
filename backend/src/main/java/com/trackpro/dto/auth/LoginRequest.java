package com.trackpro.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @Email @NotBlank @jakarta.validation.constraints.Size(max=320) String email,
        @NotBlank @jakarta.validation.constraints.Size(max=72) String password
) {
}
