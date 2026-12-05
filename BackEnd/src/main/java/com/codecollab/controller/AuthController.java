package com.codecollab.controller;

import com.codecollab.dto.request.LoginRequest;
import com.codecollab.dto.request.RegisterRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.AuthResponse;
import com.codecollab.security.RateLimiterService;
import com.codecollab.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "Endpoints for user registration and login")
public class AuthController {

    private final AuthService authService;
    private final RateLimiterService rateLimiterService;

    public AuthController(AuthService authService) {
        this(authService, null);
    }

    @Autowired
    public AuthController(AuthService authService,
                          @Autowired(required = false) RateLimiterService rateLimiterService) {
        this.authService = authService;
        this.rateLimiterService = rateLimiterService;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a new user account")
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request,
                                                              HttpServletRequest httpRequest) {
        if (rateLimiterService != null) {
            rateLimiterService.checkOrThrow(
                    "auth:register:" + resolveClientKey(httpRequest),
                    RateLimiterService.AUTH_REGISTER_MAX_REQUESTS,
                    RateLimiterService.AUTH_REGISTER_WINDOW_MS,
                    "Too many registration attempts. Please try again later."
            );
        }
        AuthResponse response = authService.register(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("User registered successfully", response));
    }

    @PostMapping("/login")
    @Operation(summary = "Login with email and password")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request,
                                                           HttpServletRequest httpRequest) {
        if (rateLimiterService != null) {
            rateLimiterService.checkOrThrow(
                    "auth:login:" + resolveClientKey(httpRequest),
                    RateLimiterService.AUTH_LOGIN_MAX_REQUESTS,
                    RateLimiterService.AUTH_LOGIN_WINDOW_MS,
                    "Too many login attempts. Please try again later."
            );
        }
        AuthResponse response = authService.login(request);
        return ResponseEntity.ok(ApiResponse.success("Login successful", response));
    }

    private String resolveClientKey(HttpServletRequest request) {
        if (request == null || request.getRemoteAddr() == null || request.getRemoteAddr().isBlank()) {
            return "unknown";
        }
        return request.getRemoteAddr().trim();
    }
}
