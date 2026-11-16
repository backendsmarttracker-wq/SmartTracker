package com.trackpro.geocode;

import java.util.Optional;

/** Resolves rounded coordinates to a human-readable label. Implementations must not log credentials. */
public interface ReverseGeocodeProvider {
    boolean enabled();
    Optional<String> reverse(double lat,double lon);
}
