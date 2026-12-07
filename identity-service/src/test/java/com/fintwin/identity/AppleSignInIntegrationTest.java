package com.fintwin.identity;

import com.fintwin.identity.security.AppleTokenVerifier;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.security.KeyPair;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Sign in with Apple through the real controller, service and database. */
class AppleSignInIntegrationTest extends AbstractIdentityIntegrationTest {

    static final KeyPair APPLE = Jwts.SIG.RS256.keyPair().build();
    @Autowired AppleTokenVerifier verifier;

    @BeforeEach
    void fakeApple() {
        verifier.useKeySource(kid -> "k1".equals(kid) ? APPLE.getPublic() : null);
    }

    static String token(String email) {
        Instant now = Instant.now();
        return Jwts.builder().header().keyId("k1").and()
                .issuer(AppleTokenVerifier.ISSUER).audience().add("ai.fintwin.app").and().subject("sub-" + email)
                .claim("email", email).claim("email_verified", "true")
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(10, ChronoUnit.MINUTES)))
                .signWith(APPLE.getPrivate()).compact();
    }

    @Test
    void theFirstSignInCreatesTheAccountWithTheNameTheAppPasses() {
        ResponseEntity<Map> r = postJson("/api/auth/apple", Map.of("identityToken", token("apple-new@test.io"), "fullName", "Asha Rao"));
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody()).containsKeys("accessToken", "refreshToken").containsEntry("fullName", "Asha Rao");

        // later sign-ins carry no name and keep the stored one
        ResponseEntity<Map> again = postJson("/api/auth/apple", Map.of("identityToken", token("apple-new@test.io")));
        assertThat(again.getBody()).containsEntry("fullName", "Asha Rao");
    }

    @Test
    void anUnverifiedLocalSignupForTheSameEmailIsTakenOverSafely() {
        String email = "apple-takeover@test.io";
        postJson("/api/auth/register", Map.of("fullName", "Squatter", "email", email, "password", "Test1234!", "consentGiven", true));
        assertThat(postJson("/api/auth/apple", Map.of("identityToken", token(email))).getStatusCode()).isEqualTo(HttpStatus.OK);
        // the password the squatter chose no longer works
        assertThat(postJson("/api/auth/login", Map.of("email", email, "password", "Test1234!")).getStatusCode().is2xxSuccessful()).isFalse();
    }

    @Test
    void aForgedTokenIsRefused() {
        KeyPair stranger = Jwts.SIG.RS256.keyPair().build();
        Instant now = Instant.now();
        String forged = Jwts.builder().header().keyId("k1").and()
                .issuer(AppleTokenVerifier.ISSUER).audience().add("ai.fintwin.app").and().subject("x")
                .claim("email", "victim@test.io").claim("email_verified", "true")
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(5, ChronoUnit.MINUTES)))
                .signWith(stranger.getPrivate()).compact();
        assertThat(postJson("/api/auth/apple", Map.of("identityToken", forged)).getStatusCode().is2xxSuccessful()).isFalse();
    }
}
