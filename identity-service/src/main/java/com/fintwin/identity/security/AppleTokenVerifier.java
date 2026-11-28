package com.fintwin.identity.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.ProtectedHeader;
import io.jsonwebtoken.security.Jwk;
import io.jsonwebtoken.security.JwkSet;
import io.jsonwebtoken.security.Jwks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.Key;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/**
 * Checks a Sign in with Apple identity token: signed by one of Apple's
 * published keys, issued by Apple, for this app's bundle id, not expired, and
 * issued in the last ten minutes (a token is used once, straight after the
 * Apple sheet closes, so an old one is a replay).
 *
 * Apple's keys rotate; they're cached for six hours and fetched again, at
 * most once a minute, when a token names a key that isn't in the cache.
 */
@Component
public class AppleTokenVerifier {

    public static final String ISSUER = "https://appleid.apple.com";
    static final URI KEYS = URI.create("https://appleid.apple.com/auth/keys");
    static final Duration CACHE = Duration.ofHours(6);
    static final Duration REFETCH_GAP = Duration.ofMinutes(1);
    static final Duration MAX_AGE = Duration.ofMinutes(10);

    /** What FinTwin needs from a verified token. */
    public record AppleUser(String subject, String email, boolean emailVerified, boolean privateRelay) {}

    private final List<String> audiences;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    /** Test hook: replaces the download of Apple's keys. */
    private Function<String, Key> keySource;

    private volatile Map<String, Key> keys = Map.of();
    private volatile Instant fetchedAt = Instant.EPOCH;

    public AppleTokenVerifier(@Value("${apple.audiences:ai.fintwin.app}") String audiences) {
        this.audiences = Arrays.stream(audiences.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** For tests: look keys up here instead of at Apple. */
    public void useKeySource(Function<String, Key> source) {
        this.keySource = source;
    }

    public AppleUser verify(String identityToken) {
        if (identityToken == null || identityToken.isBlank()) throw new IllegalArgumentException("Apple token must not be empty");
        if (audiences.isEmpty()) throw new IllegalStateException("Sign in with Apple isn't set up");
        Claims c;
        try {
            c = Jwts.parser()
                    .keyLocator(new LocatorAdapter<Key>() {
                        @Override
                        protected Key locate(ProtectedHeader header) {
                            Key k = keyFor(header.getKeyId());
                            if (k == null) throw new JwtException("Unknown Apple signing key");
                            return k;
                        }
                    })
                    .requireIssuer(ISSUER)
                    .clockSkewSeconds(60)
                    .build()
                    .parseSignedClaims(identityToken)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Apple sign-in couldn't be verified");
        }
        Set<String> aud = c.getAudience() == null ? Set.of() : c.getAudience();
        if (aud.stream().noneMatch(audiences::contains)) throw new IllegalArgumentException("Apple sign-in was for another app");
        Date iat = c.getIssuedAt();
        if (iat == null || iat.toInstant().isBefore(Instant.now().minus(MAX_AGE))) {
            throw new IllegalArgumentException("Apple sign-in expired. Try again.");
        }
        String email = c.get("email", String.class);
        return new AppleUser(c.getSubject(), email == null ? null : email.trim().toLowerCase(Locale.ROOT),
                truthy(c.get("email_verified")), truthy(c.get("is_private_email")));
    }

    /** Apple sends these as booleans or as the strings "true"/"false". */
    static boolean truthy(Object v) {
        return v instanceof Boolean b ? b : v != null && "true".equalsIgnoreCase(v.toString());
    }

    private Key keyFor(String kid) {
        if (kid == null) return null;
        if (keySource != null) return keySource.apply(kid);
        Instant now = Instant.now();
        Key k = keys.get(kid);
        boolean stale = fetchedAt.plus(CACHE).isBefore(now);
        boolean mayRefetch = fetchedAt.plus(REFETCH_GAP).isBefore(now);
        if ((k == null && mayRefetch) || stale) {
            refresh();
            k = keys.get(kid);
        }
        return k;
    }

    private synchronized void refresh() {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(KEYS).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            fetchedAt = Instant.now();
            if (r.statusCode() != 200) return;
            JwkSet set = Jwks.setParser().build().parse(r.body());
            Map<String, Key> next = new HashMap<>();
            for (Jwk<?> jwk : set) {
                if (jwk.getId() != null) next.put(jwk.getId(), jwk.toKey());
            }
            if (!next.isEmpty()) keys = Map.copyOf(next);
        } catch (Exception e) {
            fetchedAt = Instant.now();   // don't hammer Apple when it's unreachable; keep the old keys
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }
}
