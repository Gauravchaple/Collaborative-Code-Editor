package com.codecollab.security;

import com.codecollab.controller.AuthController;
import com.codecollab.controller.CollaborationRoomController;
import com.codecollab.dto.request.LoginRequest;
import com.codecollab.dto.request.RegisterRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.AuthResponse;
import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.ExecutionResponse;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.GlobalExceptionHandler;
import com.codecollab.exception.TooManyRequestsException;
import com.codecollab.execution.DockerExecutionServiceImpl;
import com.codecollab.service.AuthService;
import com.codecollab.service.CollaborationRoomService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Stage75SecurityHardeningTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("AUD-11: RateLimiterService enforces fixed-window limits and resets after window expires")
    void testRateLimiterWindowEnforcementAndReset() {
        AtomicLong nowMs = new AtomicLong(1_000_000L);
        RateLimiterService limiter = new RateLimiterService(nowMs::get);

        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.tryAcquire("test:key", 3, 10_000L));
        }
        assertFalse(limiter.tryAcquire("test:key", 3, 10_000L));
        assertThrows(TooManyRequestsException.class,
                () -> limiter.checkOrThrow("test:key", 3, 10_000L, "Limit exceeded"));

        // Different key has independent quota
        assertTrue(limiter.tryAcquire("test:other", 3, 10_000L));

        // Advance clock past windowMs -> resets cleanly
        nowMs.addAndGet(10_001L);
        assertTrue(limiter.tryAcquire("test:key", 3, 10_000L));
    }

    @Test
    @DisplayName("AUD-11: AuthController returns 429 Too Many Requests when login or registration rate limit is exceeded")
    void testAuthEndpointsRateLimited() throws Exception {
        AuthService authService = mock(AuthService.class);
        when(authService.login(any(LoginRequest.class))).thenReturn(AuthResponse.builder().token("ok").build());
        when(authService.register(any(RegisterRequest.class))).thenReturn(AuthResponse.builder().token("ok").build());

        RateLimiterService rateLimiter = new RateLimiterService();
        AuthController controller = new AuthController(authService, rateLimiter);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        LoginRequest login = LoginRequest.builder()
                .email("user@codecollab.io")
                .password("secret123")
                .build();

        for (int i = 0; i < RateLimiterService.AUTH_LOGIN_MAX_REQUESTS; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(login))
                            .with(req -> {
                                req.setRemoteAddr("10.0.0.42");
                                return req;
                            }))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login))
                        .with(req -> {
                            req.setRemoteAddr("10.0.0.42");
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false));

        RegisterRequest register = RegisterRequest.builder()
                .fullName("Jane Doe")
                .email("jane@codecollab.io")
                .password("secret123")
                .confirmPassword("secret123")
                .build();

        for (int i = 0; i < RateLimiterService.AUTH_REGISTER_MAX_REQUESTS; i++) {
            mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(register))
                            .with(req -> {
                                req.setRemoteAddr("10.0.0.42");
                                return req;
                            }))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(register))
                        .with(req -> {
                            req.setRemoteAddr("10.0.0.42");
                            return req;
                        }))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("AUD-11: Room join endpoint returns 429 Too Many Requests when per-user rate limit is exceeded")
    void testRoomJoinRateLimited() throws Exception {
        CollaborationRoomService roomService = mock(CollaborationRoomService.class);
        when(roomService.joinRoom("CC-123456", 7L)).thenReturn(
                CollaborationRoomResponse.builder().id(1L).roomCode("CC-123456").active(true).build()
        );

        RateLimiterService rateLimiter = new RateLimiterService();
        CollaborationRoomController controller = new CollaborationRoomController(roomService, rateLimiter);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        User user = User.builder().id(7L).email("u7@codecollab.io").fullName("User 7").password("x").role(Role.ROLE_USER).build();
        CustomUserDetails details = new CustomUserDetails(user);
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());

        try {
            SecurityContextHolder.getContext().setAuthentication(auth);
            for (int i = 0; i < RateLimiterService.ROOM_JOIN_MAX_REQUESTS; i++) {
                mockMvc.perform(post("/api/rooms/CC-123456/join"))
                        .andExpect(status().isOk());
            }

            mockMvc.perform(post("/api/rooms/CC-123456/join"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.success").value(false));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("AUD-14: CorrelationIdFilter preserves safe IDs, replaces unsafe ones, and cleans MDC")
    void testCorrelationIdFilterBehavior() throws ServletException, IOException {
        CorrelationIdFilter filter = new CorrelationIdFilter();

        MockHttpServletRequest validReq = new MockHttpServletRequest();
        validReq.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-trace_12345");
        MockHttpServletResponse validResp = new MockHttpServletResponse();
        filter.doFilter(validReq, validResp, new MockFilterChain());

        assertEquals("req-trace_12345", validResp.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER));
        assertNull(MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY));

        MockHttpServletRequest unsafeReq = new MockHttpServletRequest();
        unsafeReq.addHeader(CorrelationIdFilter.CORRELATION_ID_HEADER, "bad\r\nheader injection");
        MockHttpServletResponse unsafeResp = new MockHttpServletResponse();
        filter.doFilter(unsafeReq, unsafeResp, new MockFilterChain());

        String generated = unsafeResp.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
        assertNotNull(generated);
        assertNotEquals("bad\r\nheader injection", generated);
        assertTrue(generated.matches("^[A-Za-z0-9_-]{1,64}$"));
        assertNull(MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY));
    }

    @Test
    @DisplayName("AUD-14: GlobalExceptionHandler and JwtAuthenticationEntryPoint hide internal exception messages")
    void testSafeClientErrorResponses() throws Exception {
        MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY, "corr-75-abc");
        try {
            GlobalExceptionHandler handler = new GlobalExceptionHandler();
            ResponseEntity<ApiResponse<String>> entity = handler.handleGlobalException(
                    new RuntimeException("jdbc:mysql://internal-db-host:3306/prod?password=secret")
            );
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, entity.getStatusCode());
            assertNotNull(entity.getBody());
            assertFalse(entity.getBody().getMessage().contains("internal-db-host"));
            assertFalse(entity.getBody().getMessage().contains("secret"));
            assertTrue(entity.getBody().getMessage().contains("corr-75-abc"));

            JwtAuthenticationEntryPoint entryPoint = new JwtAuthenticationEntryPoint();
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/projects");
            MockHttpServletResponse resp = new MockHttpServletResponse();
            AuthenticationException authEx = new BadCredentialsException("Internal stack/JWT parser failure detail");

            entryPoint.commence(req, resp, authEx);

            assertEquals(401, resp.getStatus());
            assertEquals("corr-75-abc", resp.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER));
            String body = resp.getContentAsString();
            assertFalse(body.contains("Internal stack/JWT parser failure detail"));
            assertTrue(body.contains("corr-75-abc"));
        } finally {
            MDC.clear();
        }
    }

    @Test
    @DisplayName("AUD-14: DockerExecutionServiceImpl masks internal engine exception messages in stderr")
    void testDockerExecutionMasksInternalExceptionMessage() {
        DockerExecutionServiceImpl service = new DockerExecutionServiceImpl();

        // Invalid executable path guarantees IOException on ProcessBuilder.start() without Docker daemon
        ProcessBuilder failingPb = new ProcessBuilder(List.of("nonexistent-binary-path-xyz-secret-internal"));
        ExecutionResponse response = invokeContainerStartFailure(service, failingPb);

        assertEquals("ERROR", response.getStatus());
        assertNotNull(response.getStderr());
        assertTrue(response.getStderr().contains("reference:"));
        assertFalse(response.getStderr().contains("nonexistent-binary-path-xyz-secret-internal"));
    }

    private ExecutionResponse invokeContainerStartFailure(DockerExecutionServiceImpl service, ProcessBuilder pb) {
        try {
            var method = DockerExecutionServiceImpl.class.getDeclaredMethod(
                    "executeContainerProcess", ProcessBuilder.class, String.class, long.class, String.class);
            method.setAccessible(true);
            return (ExecutionResponse) method.invoke(service, pb, "python", System.currentTimeMillis(), "c-test");
        } catch (Exception e) {
            fail("Failed to invoke executeContainerProcess: " + e.getMessage());
            return null;
        }
    }
}
