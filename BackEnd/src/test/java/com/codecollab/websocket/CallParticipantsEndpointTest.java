package com.codecollab.websocket;

import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.GlobalExceptionHandler;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtAuthenticationEntryPoint;
import com.codecollab.security.JwtAuthenticationFilter;
import com.codecollab.security.JwtTokenProvider;
import com.codecollab.security.SecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CollaborationWebSocketController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationEntryPoint.class,
        JwtAuthenticationFilter.class,
        GlobalExceptionHandler.class,
        StompDestinationPolicy.class,
        WebSocketRoomAuthorizationService.class
})
class CallParticipantsEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private org.springframework.messaging.simp.SimpMessagingTemplate simpMessagingTemplate;

    @MockitoBean
    private CollaborationSessionService sessionService;

    @MockitoBean
    private CollaborationRoomMemberRepository roomMemberRepository;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    private CustomUserDetails memberUser(Long id) {
        return new CustomUserDetails(User.builder()
                .id(id)
                .fullName("Alice Developer")
                .email("alice@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build());
    }

    @Test
    @DisplayName("GET /api/rooms/{roomCode}/call/participants rejects non-members with 403 Forbidden")
    void testNonMemberRejected() throws Exception {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(false);

        mockMvc.perform(get("/api/rooms/CC-123456/call/participants")
                        .with(user(memberUser(2L))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("GET /api/rooms/{roomCode}/call/participants allows active room members")
    void testActiveMemberAllowed() throws Exception {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(sessionService.getCallParticipants("CC-123456")).thenReturn(List.of(
                CallParticipant.builder().userId(1L).username("Alice Developer").build()
        ));

        mockMvc.perform(get("/api/rooms/CC-123456/call/participants")
                        .with(user(memberUser(1L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].userId").value(1))
                .andExpect(jsonPath("$[0].username").value("Alice Developer"));
    }
}
