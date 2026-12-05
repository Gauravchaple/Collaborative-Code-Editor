package com.codecollab.controller;

import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.GlobalExceptionHandler;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtAuthenticationEntryPoint;
import com.codecollab.security.JwtAuthenticationFilter;
import com.codecollab.security.JwtTokenProvider;
import com.codecollab.security.SecurityConfig;
import com.codecollab.service.CollaborationRoomService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

@WebMvcTest(controllers = CollaborationRoomController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationEntryPoint.class,
        JwtAuthenticationFilter.class,
        GlobalExceptionHandler.class
})
class CollaborationRoomControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CollaborationRoomService collaborationRoomService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    private CustomUserDetails authenticatedUser(Long userId) {
        User user = User.builder()
                .id(userId)
                .fullName("Carol Collaborator")
                .email("carol@example.com")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();
        return new CustomUserDetails(user);
    }

    @Test
    @DisplayName("Unauthenticated user cannot join room (401 Unauthorized)")
    void testUnauthenticatedJoinRejected() throws Exception {
        mockMvc.perform(post("/api/rooms/CC-123456/join"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(collaborationRoomService);
    }

    @Test
    @DisplayName("Unauthenticated user cannot leave room (401 Unauthorized)")
    void testUnauthenticatedLeaveRejected() throws Exception {
        mockMvc.perform(post("/api/rooms/CC-123456/leave"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(collaborationRoomService);
    }

    @Test
    @DisplayName("Unauthenticated user cannot fetch room details or call participants (401 Unauthorized)")
    void testUnauthenticatedRoomGetsRejected() throws Exception {
        mockMvc.perform(get("/api/rooms/CC-123456"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/rooms/CC-123456/call/participants"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(collaborationRoomService);
    }

    @Test
    @DisplayName("Authenticated user joins room using principal ID, ignoring any client-supplied body")
    void testAuthenticatedJoinUsesPrincipalId() throws Exception {
        CollaborationRoomResponse roomResponse = CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .projectId(20L)
                .projectName("Algo Project")
                .active(true)
                .build();

        when(collaborationRoomService.joinRoom("CC-123456", 2L)).thenReturn(roomResponse);

        // Even if a client sends a spoofed userId in JSON body, controller uses authenticated principal ID (2L)
        mockMvc.perform(post("/api/rooms/CC-123456/join")
                        .with(user(authenticatedUser(2L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\": 999}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomCode").value("CC-123456"));

        verify(collaborationRoomService).joinRoom("CC-123456", 2L);
    }

    @Test
    @DisplayName("Authenticated user leaves own room membership using principal ID")
    void testAuthenticatedLeaveUsesPrincipalId() throws Exception {
        mockMvc.perform(post("/api/rooms/CC-123456/leave")
                        .with(user(authenticatedUser(2L)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\": 1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(collaborationRoomService).leaveRoom("CC-123456", 2L);
    }

    @Test
    @DisplayName("Authorized member/owner can fetch room details")
    void testAuthenticatedGetRoomDetails() throws Exception {
        CollaborationRoomResponse roomResponse = CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .projectId(20L)
                .active(true)
                .build();

        when(collaborationRoomService.getRoomByCode("CC-123456", 2L)).thenReturn(roomResponse);

        mockMvc.perform(get("/api/rooms/CC-123456")
                        .with(user(authenticatedUser(2L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomCode").value("CC-123456"));
    }

    @Test
    @DisplayName("Unrelated authenticated user receives 403 Forbidden for room metadata")
    void testUnrelatedUserForbiddenForRoomDetails() throws Exception {
        when(collaborationRoomService.getRoomByCode("CC-123456", 99L))
                .thenThrow(new ForbiddenException("Forbidden: Active room membership or project ownership required"));

        mockMvc.perform(get("/api/rooms/CC-123456")
                        .with(user(authenticatedUser(99L))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("Unauthenticated user cannot access room project or files (401 Unauthorized)")
    void testUnauthenticatedRoomProjectAndFilesRejected() throws Exception {
        mockMvc.perform(get("/api/rooms/CC-123456/project"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/rooms/CC-123456/files"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(collaborationRoomService);
    }

    @Test
    @DisplayName("Owner and active guest can access room-scoped project and files")
    void testOwnerAndActiveGuestCanReadRoomProjectAndFiles() throws Exception {
        ProjectResponse projectResponse = ProjectResponse.builder()
                .id(20L)
                .name("Algo Project")
                .ownerId(1L)
                .build();
        List<FileResponse> fileResponses = List.of(
                FileResponse.builder().id(101L).fileName("Main.java").filePath("/Main.java").projectId(20L).build()
        );

        when(collaborationRoomService.getRoomProject("CC-123456", 1L)).thenReturn(projectResponse);
        when(collaborationRoomService.getRoomFiles("CC-123456", 1L)).thenReturn(fileResponses);
        when(collaborationRoomService.getRoomProject("CC-123456", 2L)).thenReturn(projectResponse);
        when(collaborationRoomService.getRoomFiles("CC-123456", 2L)).thenReturn(fileResponses);

        mockMvc.perform(get("/api/rooms/CC-123456/project").with(user(authenticatedUser(1L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(20));

        mockMvc.perform(get("/api/rooms/CC-123456/files").with(user(authenticatedUser(1L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].fileName").value("Main.java"));

        mockMvc.perform(get("/api/rooms/CC-123456/project").with(user(authenticatedUser(2L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Algo Project"));

        mockMvc.perform(get("/api/rooms/CC-123456/files").with(user(authenticatedUser(2L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].projectId").value(20));
    }

    @Test
    @DisplayName("Non-member, inactive member, closed room, or cross-room read returns 403 Forbidden")
    void testNonMemberClosedRoomAndCrossRoomRejectedWith403() throws Exception {
        when(collaborationRoomService.getRoomProject("CC-123456", 99L))
                .thenThrow(new ForbiddenException("Forbidden: Active room membership required"));
        when(collaborationRoomService.getRoomFiles("CC-123456", 99L))
                .thenThrow(new ForbiddenException("Forbidden: Active room membership required"));
        when(collaborationRoomService.getRoomProject("CC-CLOSED", 2L))
                .thenThrow(new ForbiddenException("Forbidden: Collaboration room is no longer active"));

        mockMvc.perform(get("/api/rooms/CC-123456/project").with(user(authenticatedUser(99L))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/rooms/CC-123456/files").with(user(authenticatedUser(99L))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/rooms/CC-CLOSED/project").with(user(authenticatedUser(2L))))
                .andExpect(status().isForbidden());
    }
}
