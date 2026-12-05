package com.codecollab.security;

import com.codecollab.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SecurityHardeningDevProfileWebMvcTest.DevStubEndpoints.class)
@ActiveProfiles("dev")
@Import({
        SecurityConfig.class,
        JwtAuthenticationEntryPoint.class,
        JwtAuthenticationFilter.class,
        GlobalExceptionHandler.class,
        SecurityHardeningDevProfileWebMvcTest.DevStubEndpoints.class
})
@TestPropertySource(properties = {
        "codecollab.cors.allowed-origins=http://localhost:5173"
})
class SecurityHardeningDevProfileWebMvcTest {

    @RestController
    static class DevStubEndpoints {
        @GetMapping("/actuator/health")
        ResponseEntity<String> health() {
            return ResponseEntity.ok("UP");
        }

        @GetMapping("/actuator/env")
        ResponseEntity<String> env() {
            return ResponseEntity.ok("env");
        }

        @GetMapping({"/v3/api-docs", "/swagger-ui/index.html"})
        ResponseEntity<String> swagger() {
            return ResponseEntity.ok("swagger");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @DisplayName("Dev profile permits Swagger/OpenAPI with compatible CSP while keeping non-health Actuator protected")
    void testDevProfileSwaggerAndActuatorPolicy() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self' 'unsafe-inline'")));

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized());
    }
}
