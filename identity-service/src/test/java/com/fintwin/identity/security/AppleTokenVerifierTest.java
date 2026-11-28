package com.fintwin.identity.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppleTokenVerifierTest {

    static final KeyPair APPLE = Jwts.SIG.RS256.keyPair().build();
    static final KeyPair STRANGER = Jwts.SIG.RS256.keyPair().build();
    AppleTokenVerifier verifier;

    @BeforeEach
    void setUp() {
        verifier = new AppleTokenVerifier("ai.fintwin.app");
        verifier.useKeySource(kid -> "k1".equals(kid) ? APPLE.getPublic() : null);
    }

    static String token(String kid, KeyPair keys, String issuer, String aud, Instant iat, Object verified) {
        return Jwts.builder().header().keyId(kid).and()
                .issuer(issuer).audience().add(aud).and().subject("001234.abcd")
                .claim("email", "Asha@PrivateRelay.AppleID.com").claim("email_verified", verified)
                .claim("is_private_email", "true")
                .issuedAt(Date.from(iat)).expiration(Date.from(iat.plus(10, ChronoUnit.MINUTES)))
                .signWith(keys.getPrivate()).compact();
    }

    @Test
    void aFreshTokenForThisAppIsAccepted() {
        var u = verifier.verify(token("k1", APPLE, AppleTokenVerifier.ISSUER, "ai.fintwin.app", Instant.now(), "true"));
        assertThat(u.subject()).isEqualTo("001234.abcd");
        assertThat(u.email()).isEqualTo("asha@privaterelay.appleid.com");
        assertThat(u.emailVerified()).isTrue();
        assertThat(u.privateRelay()).isTrue();
    }

    @Test
    void booleanClaimsWorkEitherWay() {
        assertThat(verifier.verify(token("k1", APPLE, AppleTokenVerifier.ISSUER, "ai.fintwin.app", Instant.now(), true))
                .emailVerified()).isTrue();
        assertThat(verifier.verify(token("k1", APPLE, AppleTokenVerifier.ISSUER, "ai.fintwin.app", Instant.now(), "false"))
                .emailVerified()).isFalse();
    }

    @Test
    void anotherAppsTokenIsRefused() {
        assertThatThrownBy(() -> verifier.verify(token("k1", APPLE, AppleTokenVerifier.ISSUER, "com.other.app", Instant.now(), "true")))
                .hasMessageContaining("another app");
    }

    @Test
    void aTokenNotSignedByAppleIsRefused() {
        assertThatThrownBy(() -> verifier.verify(token("k1", STRANGER, AppleTokenVerifier.ISSUER, "ai.fintwin.app", Instant.now(), "true")))
                .hasMessageContaining("couldn't be verified");
        assertThatThrownBy(() -> verifier.verify(token("k9", APPLE, AppleTokenVerifier.ISSUER, "ai.fintwin.app", Instant.now(), "true")))
                .hasMessageContaining("couldn't be verified");
    }

    @Test
    void theWrongIssuerOrAnOldTokenIsRefused() {
        assertThatThrownBy(() -> verifier.verify(token("k1", APPLE, "https://evil.example", "ai.fintwin.app", Instant.now(), "true")))
                .hasMessageContaining("couldn't be verified");
        // still within its expiry, but issued long before this sign-in
        assertThatThrownBy(() -> verifier.verify(token("k1", APPLE, AppleTokenVerifier.ISSUER, "ai.fintwin.app",
                Instant.now().minus(9, ChronoUnit.MINUTES).minus(5, ChronoUnit.MINUTES), "true")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void junkIsRefused() {
        assertThatThrownBy(() -> verifier.verify("not.a.token")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> verifier.verify("")).isInstanceOf(IllegalArgumentException.class);
    }
}
