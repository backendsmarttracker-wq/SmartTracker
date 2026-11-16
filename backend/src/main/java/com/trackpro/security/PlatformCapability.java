package com.trackpro.security;

/** Root-only owner, security, platform settings and inventory issuance are intentionally non-delegable. */
public enum PlatformCapability {
    ACCOUNT_READ,ACCOUNT_MANAGE,USER_READ,USER_MANAGE,DEVICE_READ,DEVICE_MANAGE,
    LICENCE_READ,LICENCE_DISTRIBUTE,SUPPORT_OPERATE,AUDIT_READ;
    public boolean write(){return name().endsWith("MANAGE")||this==LICENCE_DISTRIBUTE||this==SUPPORT_OPERATE;}
}
