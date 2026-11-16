package com.trackpro.exception;

/** The rejection must not roll back the accompanying security revocation. */
public class RefreshTokenReuseException extends UnauthorizedException {
    public RefreshTokenReuseException() { super("Refresh token expired or revoked"); }
}
