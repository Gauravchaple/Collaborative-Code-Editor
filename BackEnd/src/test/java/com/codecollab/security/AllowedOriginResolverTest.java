package com.codecollab.security;

import com.codecollab.config.OpenApiConfig;
import com.codecollab.websocket.StompAuthChannelInterceptor;
import com.codecollab.websocket.StompOutboundAuthChannelInterceptor;
import com.codecollab.websocket.WebSocketConfig;
import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.socket.config.annotation.SockJsServiceRegistration;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration;

import java.io.IOException;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AllowedOriginResolverTest {

    @Test
    @DisplayName("Rejects missing, blank, wildcard, null, and malformed CORS origins")
    void testRejectsWildcardsAndInvalidOrigins() {
        List<String> invalidConfigs = List.of(
                "",
                "   ",
                "*",
                "http://localhost:5173, *",
                "https://*.codecollab.io",
                "http://localhost:*",
                "null",
                "ftp://localhost:5173",
                "http://localhost:5173/path",
                "http://localhost:5173?foo=bar"
        );

        for (String badConfig : invalidConfigs) {
            assertThrows(
                    IllegalStateException.class,
                    () -> AllowedOriginResolver.resolveAllowedOrigins(badConfig),
                    "Expected IllegalStateException for raw origins: " + badConfig
            );
        }
        assertThrows(IllegalStateException.class, () -> AllowedOriginResolver.resolveAllowedOrigins(null));
    }

    @Test
    @DisplayName("Parses deduplicated explicit HTTP/HTTPS origins")
    void testValidExplicitOriginsResolved() {
        List<String> resolved = AllowedOriginResolver.resolveAllowedOrigins(
                " http://localhost:5173 , https://app.codecollab.io , http://localhost:5173 "
        );
        assertEquals(List.of("http://localhost:5173", "https://app.codecollab.io"), resolved);
    }

    @Test
    @DisplayName("SecurityConfig uses exact allowedOrigins without wildcard patterns")
    void testSecurityConfigCorsAllowlist() {
        SecurityConfig securityConfig = new SecurityConfig(null, null, null);
        UrlBasedCorsConfigurationSource source = (UrlBasedCorsConfigurationSource)
                securityConfig.corsConfigurationSource("http://localhost:5173,https://editor.example.com");

        CorsConfiguration cors = source.getCorsConfigurations().get("/**");
        assertNotNull(cors);
        assertEquals(List.of("http://localhost:5173", "https://editor.example.com"), cors.getAllowedOrigins());
        assertNull(cors.getAllowedOriginPatterns());
        assertEquals(Boolean.TRUE, cors.getAllowCredentials());

        assertThrows(IllegalStateException.class, () -> securityConfig.corsConfigurationSource("*"));
        assertThrows(IllegalStateException.class, () -> securityConfig.corsConfigurationSource(""));
    }

    @Test
    @DisplayName("WebSocketConfig enforces identical explicit origin allowlist without wildcards")
    void testWebSocketConfigMatchesHttpAllowlist() {
        StompAuthChannelInterceptor inbound = mock(StompAuthChannelInterceptor.class);
        StompOutboundAuthChannelInterceptor outbound = mock(StompOutboundAuthChannelInterceptor.class);

        assertThrows(IllegalStateException.class, () -> new WebSocketConfig(inbound, outbound, "*"));
        assertThrows(IllegalStateException.class, () -> new WebSocketConfig(inbound, outbound, ""));

        WebSocketConfig config = new WebSocketConfig(
                inbound,
                outbound,
                "http://localhost:5173,https://editor.example.com"
        );

        StompEndpointRegistry plainReg = mock(StompEndpointRegistry.class);
        StompWebSocketEndpointRegistration sockJsBaseReg = mock(StompWebSocketEndpointRegistration.class);
        StompWebSocketEndpointRegistration sockJsEndpointReg = mock(StompWebSocketEndpointRegistration.class);
        SockJsServiceRegistration sockJsServiceReg = mock(SockJsServiceRegistration.class);

        when(plainReg.addEndpoint("/ws")).thenReturn(sockJsBaseReg);
        when(sockJsBaseReg.setAllowedOrigins(any(String[].class))).thenReturn(sockJsEndpointReg);
        when(sockJsEndpointReg.withSockJS()).thenReturn(sockJsServiceReg);

        config.registerStompEndpoints(plainReg);

        verify(sockJsBaseReg, times(2)).setAllowedOrigins("http://localhost:5173", "https://editor.example.com");
        verify(sockJsBaseReg, never()).setAllowedOriginPatterns(any(String[].class));
    }

    @Test
    @DisplayName("OpenApiConfig loads only under dev profile and default properties disable Swagger and limit Actuator")
    void testProfileAndPropertiesDefaults() throws IOException {
        try (AnnotationConfigApplicationContext defaultCtx = new AnnotationConfigApplicationContext()) {
            defaultCtx.register(OpenApiConfig.class);
            defaultCtx.refresh();
            assertTrue(defaultCtx.getBeansOfType(OpenAPI.class).isEmpty(),
                    "OpenAPI bean must not load in default/production profile");
        }

        try (AnnotationConfigApplicationContext devCtx = new AnnotationConfigApplicationContext()) {
            devCtx.getEnvironment().setActiveProfiles("dev");
            devCtx.register(OpenApiConfig.class);
            devCtx.refresh();
            assertFalse(devCtx.getBeansOfType(OpenAPI.class).isEmpty(),
                    "OpenAPI bean should load in dev profile");
        }

        Properties baseProps = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        assertEquals("false", baseProps.getProperty("springdoc.api-docs.enabled"));
        assertEquals("false", baseProps.getProperty("springdoc.swagger-ui.enabled"));
        assertEquals("health", baseProps.getProperty("management.endpoints.web.exposure.include"));

        Properties devProps = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-dev.properties"));
        assertEquals("true", devProps.getProperty("springdoc.api-docs.enabled"));
        assertEquals("true", devProps.getProperty("springdoc.swagger-ui.enabled"));
    }
}
