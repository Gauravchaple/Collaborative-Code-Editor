package com.codecollab.service;

import com.codecollab.dto.request.LoginRequest;
import com.codecollab.dto.request.RegisterRequest;
import com.codecollab.dto.response.AuthResponse;
import com.codecollab.dto.response.UserResponse;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.BadRequestException;
import com.codecollab.mapper.UserMapper;
import com.codecollab.repository.UserRepository;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.JwtTokenProvider;
import com.codecollab.service.impl.AuthServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private JwtTokenProvider tokenProvider;

    @Mock
    private UserMapper userMapper;

    @InjectMocks
    private AuthServiceImpl authService;

    private User sampleUser;

    @BeforeEach
    void setUp() {
        sampleUser = User.builder()
                .id(1L)
                .fullName("John Doe")
                .email("john@example.com")
                .password("encodedPassword")
                .role(Role.ROLE_USER)
                .build();
    }

    @Test
    @DisplayName("Register user successfully")
    void testRegisterSuccess() {
        RegisterRequest request = RegisterRequest.builder()
                .fullName("John Doe")
                .email("john@example.com")
                .password("password123")
                .confirmPassword("password123")
                .build();

        when(userRepository.existsByEmail("john@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("encodedPassword");
        when(userRepository.save(any(User.class))).thenReturn(sampleUser);

        Authentication auth = mock(Authentication.class);
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class))).thenReturn(auth);
        when(tokenProvider.generateToken(auth)).thenReturn("mockJwtToken");

        AuthResponse response = authService.register(request);

        assertNotNull(response);
        assertEquals("mockJwtToken", response.getToken());
        assertEquals("john@example.com", response.getEmail());
        assertEquals("John Doe", response.getFullName());
        verify(userRepository).save(any(User.class));
    }

    @Test
    @DisplayName("Register fails when passwords do not match")
    void testRegisterPasswordMismatch() {
        RegisterRequest request = RegisterRequest.builder()
                .fullName("John Doe")
                .email("john@example.com")
                .password("password123")
                .confirmPassword("password456")
                .build();

        assertThrows(BadRequestException.class, () -> authService.register(request));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("Register fails with non-enumerating message when email is already taken")
    void testRegisterDuplicateEmail() {
        RegisterRequest request = RegisterRequest.builder()
                .fullName("John Doe")
                .email("john@example.com")
                .password("password123")
                .confirmPassword("password123")
                .build();

        when(userRepository.existsByEmail("john@example.com")).thenReturn(true);

        BadRequestException ex = assertThrows(BadRequestException.class, () -> authService.register(request));
        assertFalse(ex.getMessage().toLowerCase().contains("already registered"));
        assertFalse(ex.getMessage().toLowerCase().contains("john@example.com"));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    @DisplayName("Login user successfully")
    void testLoginSuccess() {
        LoginRequest request = LoginRequest.builder()
                .email("john@example.com")
                .password("password123")
                .build();

        Authentication auth = mock(Authentication.class);
        CustomUserDetails userDetails = new CustomUserDetails(sampleUser);

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class))).thenReturn(auth);
        when(auth.getPrincipal()).thenReturn(userDetails);
        when(tokenProvider.generateToken(auth)).thenReturn("mockLoginToken");

        AuthResponse response = authService.login(request);

        assertNotNull(response);
        assertEquals("mockLoginToken", response.getToken());
        assertEquals("john@example.com", response.getEmail());
    }

    @Test
    @DisplayName("Get current user profile")
    void testGetCurrentUser() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(sampleUser));
        when(userMapper.toResponse(sampleUser)).thenReturn(UserResponse.builder()
                .id(1L)
                .fullName("John Doe")
                .email("john@example.com")
                .role("ROLE_USER")
                .build());

        UserResponse response = authService.getCurrentUser(1L);

        assertNotNull(response);
        assertEquals("John Doe", response.getFullName());
        assertEquals("john@example.com", response.getEmail());
    }
}
