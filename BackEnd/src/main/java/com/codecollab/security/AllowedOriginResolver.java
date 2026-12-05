package com.codecollab.security;

import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Parses and strictly validates explicit HTTP/HTTPS CORS and WebSocket origin allowlists.
 * Wildcards, null origins, and empty configurations are rejected to prevent silent fallback.
 */
public final class AllowedOriginResolver {

    private AllowedOriginResolver() {
    }

    public static List<String> resolveAllowedOrigins(String rawAllowedOrigins) {
        if (!StringUtils.hasText(rawAllowedOrigins)) {
            throw new IllegalStateException(
                    "CORS configuration error: codecollab.cors.allowed-origins (CORS_ALLOWED_ORIGINS) " +
                            "must specify at least one explicit origin."
            );
        }

        Set<String> validated = new LinkedHashSet<>();
        for (String token : rawAllowedOrigins.split(",")) {
            String candidate = token.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            if (candidate.contains("*") || "null".equalsIgnoreCase(candidate)) {
                throw new IllegalStateException(
                        "CORS configuration error: wildcard or 'null' origins are not allowed: " + candidate
                );
            }
            URI uri;
            try {
                uri = URI.create(candidate);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("CORS configuration error: invalid origin URI: " + candidate, ex);
            }
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                throw new IllegalStateException(
                        "CORS configuration error: origin must use http or https scheme: " + candidate
                );
            }
            if (!StringUtils.hasText(uri.getHost())
                    || StringUtils.hasText(uri.getRawPath())
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null) {
                throw new IllegalStateException(
                        "CORS configuration error: origin must contain only scheme, host, and optional port: " + candidate
                );
            }
            validated.add(candidate);
        }

        if (validated.isEmpty()) {
            throw new IllegalStateException(
                    "CORS configuration error: codecollab.cors.allowed-origins (CORS_ALLOWED_ORIGINS) " +
                            "must specify at least one explicit origin."
            );
        }

        return new ArrayList<>(validated);
    }
}
