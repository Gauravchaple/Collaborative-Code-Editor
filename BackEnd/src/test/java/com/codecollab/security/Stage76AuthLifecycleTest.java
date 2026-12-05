package com.codecollab.security;

import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.repository.UserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Stage76AuthLifecycleTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("codecollab-stage76-auth-test-key!".getBytes(StandardCharsets.UTF_8));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("AUD-16: JwtAuthenticationFilter parses token once and rejects disabled, locked, and expired accounts")
    void testJwtFilterSingleParseAndAccountFlags() throws Exception {
        JwtTokenProvider realProvider = new JwtTokenProvider(TEST_SECRET, 60_000L);
        JwtTokenProvider spyProvider = spy(realProvider);
        CustomUserDetailsService userDetailsService = mock(CustomUserDetailsService.class);

        User activeEntity = User.builder()
                .id(10L)
                .fullName("Alice Dev")
                .email("alice@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();
        CustomUserDetails activeDetails = new CustomUserDetails(activeEntity);
        Authentication sourceAuth = new UsernamePasswordAuthenticationToken(activeDetails, null, activeDetails.getAuthorities());
        String jwt = spyProvider.generateToken(sourceAuth);

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(spyProvider, userDetailsService);

        // 1. Disabled account -> rejected (SecurityContext remains empty)
        UserDetails disabled = mock(UserDetails.class);
        when(disabled.isEnabled()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(disabled);

        MockHttpServletRequest req1 = new MockHttpServletRequest();
        req1.addHeader("Authorization", "Bearer " + jwt);
        FilterChain chain1 = mock(FilterChain.class);
        filter.doFilter(req1, new MockHttpServletResponse(), chain1);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(chain1).doFilter(any(), any());
        verify(spyProvider, times(1)).parseAndValidateClaims(jwt);
        verify(spyProvider, never()).validateToken(any());
        verify(spyProvider, never()).getUsernameFromToken(any());

        // 2. Locked account -> rejected
        UserDetails locked = mock(UserDetails.class);
        when(locked.isEnabled()).thenReturn(true);
        when(locked.isAccountNonLocked()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(locked);

        MockHttpServletRequest req2 = new MockHttpServletRequest();
        req2.addHeader("Authorization", "Bearer " + jwt);
        filter.doFilter(req2, new MockHttpServletResponse(), mock(FilterChain.class));
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // 3. Expired account / expired credentials -> rejected
        UserDetails expired = mock(UserDetails.class);
        when(expired.isEnabled()).thenReturn(true);
        when(expired.isAccountNonLocked()).thenReturn(true);
        when(expired.isAccountNonExpired()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(expired);

        MockHttpServletRequest req3 = new MockHttpServletRequest();
        req3.addHeader("Authorization", "Bearer " + jwt);
        filter.doFilter(req3, new MockHttpServletResponse(), mock(FilterChain.class));
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        UserDetails credsExpired = mock(UserDetails.class);
        when(credsExpired.isEnabled()).thenReturn(true);
        when(credsExpired.isAccountNonLocked()).thenReturn(true);
        when(credsExpired.isAccountNonExpired()).thenReturn(true);
        when(credsExpired.isCredentialsNonExpired()).thenReturn(false);
        when(userDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(credsExpired);

        MockHttpServletRequest req4 = new MockHttpServletRequest();
        req4.addHeader("Authorization", "Bearer " + jwt);
        filter.doFilter(req4, new MockHttpServletResponse(), mock(FilterChain.class));
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // 4. Valid active account -> authenticated cleanly
        when(userDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(activeDetails);
        MockHttpServletRequest req5 = new MockHttpServletRequest();
        req5.addHeader("Authorization", "Bearer " + jwt);
        filter.doFilter(req5, new MockHttpServletResponse(), mock(FilterChain.class));
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(activeDetails, SecurityContextHolder.getContext().getAuthentication().getPrincipal());
    }

    @Test
    @DisplayName("AUD-16: CustomUserDetailsService normalizes mixed-case and whitespace emails before repository lookup")
    void testEmailNormalizationOnUserDetailsLookup() {
        UserRepository userRepository = mock(UserRepository.class);
        User user = User.builder()
                .id(12L)
                .fullName("Bob Dev")
                .email("bob@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();
        when(userRepository.findByEmail("bob@codecollab.io")).thenReturn(Optional.of(user));

        CustomUserDetailsService service = new CustomUserDetailsService(userRepository);
        UserDetails loaded = service.loadUserByUsername("  BOB@CodeCollab.IO  ");

        assertNotNull(loaded);
        assertEquals("bob@codecollab.io", loaded.getUsername());
        verify(userRepository).findByEmail("bob@codecollab.io");

        assertThrows(UsernameNotFoundException.class, () -> service.loadUserByUsername("   "));
    }
}
