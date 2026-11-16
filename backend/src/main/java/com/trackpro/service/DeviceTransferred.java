package com.trackpro.service;

import java.time.Instant;
import java.util.UUID;

/** Published inside the transfer transaction; listeners act after commit. */
public record DeviceTransferred(UUID deviceId,String simNumber,Instant dataVisibleFrom){}
