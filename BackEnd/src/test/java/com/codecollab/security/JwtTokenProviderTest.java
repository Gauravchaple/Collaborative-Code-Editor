package com.codecollab.security;

import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenProviderTest {

    // 32-byte (44-char) standard Base64 key strictly for tests
    private static final String TEST_BASE64_SECRET_32 =
            Base64.getEncoder().encodeToString("0123456789ABCDEF0123456789ABCDEF".getBytes(StandardCharsets.UTF_8));
    private static final long EXPIRATION_MS = 3600000; // 1 hour

    private JwtTokenProvider tokenProvider;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider(TEST_BASE64_SECRET_32, EXPIRATION_MS);
    }

    @Test
    @DisplayName("Generate, validate, and parse JWT token with valid 32-byte Base64 secret")
    void testGenerateAndValidateToken() {
        User user = User.builder()
                .id(42L)
                .fullName("Test User")
                .email("test@codecollab.io")
                .role(Role.ROLE_USER)
                .build();

        CustomUserDetails userDetails = new CustomUserDetails(user);
        Authentication auth = new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());

        String token = tokenProvider.generateToken(auth);

        assertNotNull(token);
        assertTrue(tokenProvider.validateToken(token));
        assertEquals("test@codecollab.io", tokenProvider.getUsernameFromToken(token));
        assertEquals(42L, tokenProvider.getUserIdFromToken(token));
    }

    @Test
    @DisplayName("Validation fails for invalid token string")
    void testInvalidToken() {
        assertFalse(tokenProvider.validateToken("invalid.jwt.token"));
    }

    @Test
    @DisplayName("Existing valid token continues to validate when same configured Base64 secret is used")
    void testExistingTokenCompatibilityWithConfiguredSecret() {
        String preExistingSecret = Base64.getEncoder().encodeToString(
                "LegacyCompatibleConfiguredSecret0123456789ABCDEF".getBytes(StandardCharsets.UTF_8));
        byte[] decoded = Base64.getDecoder().decode(preExistingSecret);
        Date now = new Date();
        String existingToken = Jwts.builder()
                .subject("existing@codecollab.io")
                .claim("userId", 99L)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + EXPIRATION_MS))
                .signWith(Keys.hmacShaKeyFor(decoded))
                .compact();

        JwtTokenProvider reloadedProvider = new JwtTokenProvider(preExistingSecret, EXPIRATION_MS);
        assertTrue(reloadedProvider.validateToken(existingToken));
        assertEquals("existing@codecollab.io", reloadedProvider.getUsernameFromToken(existingToken));
        assertEquals(99L, reloadedProvider.getUserIdFromToken(existingToken));
    }

    @Test
    @DisplayName("Startup fails cleanly when JWT secret is missing or blank")
    void testMissingOrBlankSecretFails() {
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider(null, EXPIRATION_MS));
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider("", EXPIRATION_MS));
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider("   ", EXPIRATION_MS));
    }

    @Test
    @DisplayName("Startup fails without exposing secret when secret is invalid Base64")
    void testInvalidBase64SecretFailsSafely() {
        String badSecret = "not_valid_base64!@#$secret";
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> new JwtTokenProvider(badSecret, EXPIRATION_MS)
        );
        assertFalse(ex.getMessage().contains(badSecret));
    }

    @Test
    @DisplayName("Startup fails without exposing secret when decoded secret is shorter than 32 bytes")
    void testWeakSecretUnder32BytesFailsSafely() {
        String weakSecret = Base64.getEncoder().encodeToString("short-secret-16b".getBytes(StandardCharsets.UTF_8));
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> new JwtTokenProvider(weakSecret, EXPIRATION_MS)
        );
        assertTrue(ex.getMessage().contains("32 bytes"));
        assertFalse(ex.getMessage().contains(weakSecret));
    }

    @Test
    @DisplayName("Spring application context fails startup when JWT_SECRET is not configured")
    void testSpringStartupFailsWithoutJwtSecret() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(PropertySourcesPlaceholderConfigurer.class);
            ctx.register(JwtTokenProvider.class);
            BeanCreationException ex = assertThrows(BeanCreationException.class, ctx::refresh);
            Throwable root = ex.getMostSpecificCause();
            assertInstanceOf(IllegalStateException.class, root);
            assertTrue(root.getMessage().contains("must be explicitly configured"));
        }
    }
}
