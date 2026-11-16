package com.trackpro.dto.auth;

import jakarta.validation.constraints.NotBlank;

public record RefreshRequest(
        @NotBlank @jakarta.validation.constraints.Size(max=128) String refreshToken
) {
}
