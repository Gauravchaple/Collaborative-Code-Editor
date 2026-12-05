package com.codecollab.integration;

import com.codecollab.controller.CollaborationRoomController;
import com.codecollab.controller.FileController;
import com.codecollab.controller.ProjectController;
import com.codecollab.controller.UserController;
import com.codecollab.dto.request.FileCreateRequest;
import com.codecollab.dto.request.FileUpdateRequest;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.GlobalExceptionHandler;
import com.codecollab.mapper.FileMapper;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.mapper.RoomMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.security.CorrelationIdFilter;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtAuthenticationEntryPoint;
import com.codecollab.security.JwtAuthenticationFilter;
import com.codecollab.security.JwtTokenProvider;
import com.codecollab.security.RateLimiterService;
import com.codecollab.security.SecurityConfig;
import com.codecollab.service.AuthService;
import com.codecollab.service.impl.CollaborationRoomServiceImpl;
import com.codecollab.service.impl.FileServiceImpl;
import com.codecollab.service.impl.ProjectServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full Spring Security filter-chain + controller + real service-authorization integration test.
 * Exercises CorrelationIdFilter, JwtAuthenticationFilter, JwtTokenProvider, SecurityConfig,
 * ProjectServiceImpl, FileServiceImpl, and CollaborationRoomServiceImpl together.
 */
@WebMvcTest(controllers = {
        ProjectController.class,
        FileController.class,
        CollaborationRoomController.class,
        UserController.class
})
@Import({
        SecurityConfig.class,
        CorrelationIdFilter.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        GlobalExceptionHandler.class,
        RateLimiterService.class,
        ProjectMapper.class,
        FileMapper.class,
        RoomMapper.class,
        ProjectServiceImpl.class,
        FileServiceImpl.class,
        CollaborationRoomServiceImpl.class,
        BackendSecurityIntegrationTest.JwtTestConfig.class
})
@TestPropertySource(properties = {
        "codecollab.cors.allowed-origins=http://localhost:5173"
})
class BackendSecurityIntegrationTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("codecollab-backend-security-test-key!".getBytes(StandardCharsets.UTF_8));

    @TestConfiguration
    static class JwtTestConfig {
        @Bean
        JwtTokenProvider jwtTokenProvider() {
            return new JwtTokenProvider(TEST_SECRET, 3_600_000L);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    @MockitoBean
    private ProjectRepository projectRepository;

    @MockitoBean
    private FileRepository fileRepository;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private CollaborationRoomRepository collaborationRoomRepository;

    @MockitoBean
    private CollaborationRoomMemberRepository collaborationRoomMemberRepository;

    @MockitoBean
    private AuthService authService;

    private Project project;
    private FileEntity file5;
    private CollaborationRoom room;
    private String ownerJwt;
    private String guestJwt;
    private String outsiderJwt;
    private String disabledJwt;

    @BeforeEach
    void setUp() {
        User owner = User.builder().id(1L).fullName("Alice Owner").email("alice@codecollab.io").password("x").role(Role.ROLE_USER).build();
        User guest = User.builder().id(2L).fullName("Bob Guest").email("bob@codecollab.io").password("x").role(Role.ROLE_USER).build();
        User outsider = User.builder().id(3L).fullName("Eve Outsider").email("eve@codecollab.io").password("x").role(Role.ROLE_USER).build();

        CustomUserDetails ownerDetails = new CustomUserDetails(owner);
        CustomUserDetails guestDetails = new CustomUserDetails(guest);
        CustomUserDetails outsiderDetails = new CustomUserDetails(outsider);

        UserDetails disabledDetails = mock(UserDetails.class);
        when(disabledDetails.isEnabled()).thenReturn(false);

        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(ownerDetails);
        when(customUserDetailsService.loadUserByUsername("bob@codecollab.io")).thenReturn(guestDetails);
        when(customUserDetailsService.loadUserByUsername("eve@codecollab.io")).thenReturn(outsiderDetails);
        when(customUserDetailsService.loadUserByUsername("locked@codecollab.io")).thenReturn(disabledDetails);

        ownerJwt = jwtTokenProvider.generateToken(new UsernamePasswordAuthenticationToken(ownerDetails, null, ownerDetails.getAuthorities()));
        guestJwt = jwtTokenProvider.generateToken(new UsernamePasswordAuthenticationToken(guestDetails, null, guestDetails.getAuthorities()));
        outsiderJwt = jwtTokenProvider.generateToken(new UsernamePasswordAuthenticationToken(outsiderDetails, null, outsiderDetails.getAuthorities()));

        User disabledEntity = User.builder().id(4L).fullName("Locked User").email("locked@codecollab.io").password("x").role(Role.ROLE_USER).build();
        CustomUserDetails disabledTokenPrincipal = new CustomUserDetails(disabledEntity);
        disabledJwt = jwtTokenProvider.generateToken(
                new UsernamePasswordAuthenticationToken(disabledTokenPrincipal, null, disabledTokenPrincipal.getAuthorities()));

        project = Project.builder().id(20L).name("Owner Repo").description("Repo").owner(owner).build();
        file5 = FileEntity.builder().id(5L).fileName("Main.java").filePath("/Main.java").content("class Main{}").language("java").project(project).build();
        room = CollaborationRoom.builder().id(50L).roomCode("CC-123456").project(project).createdBy(owner).active(true).build();

        when(projectRepository.findById(20L)).thenReturn(Optional.of(project));
        when(fileRepository.findById(5L)).thenReturn(Optional.of(file5));
        when(fileRepository.findByProjectIdOrderByFilePathAsc(20L)).thenReturn(List.of(file5));
        when(fileRepository.countByProjectId(20L)).thenReturn(1L);
        when(collaborationRoomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 3L)).thenReturn(false);
    }

    @Test
    @DisplayName("Filter chain blocks missing/invalid JWTs and disabled accounts with 401 and sets Correlation ID")
    void testFilterChainRejectsUnauthenticatedInvalidAndDisabledAccounts() throws Exception {
        mockMvc.perform(get("/api/projects/20"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(CorrelationIdFilter.CORRELATION_ID_HEADER));

        mockMvc.perform(get("/api/projects/20")
                        .header("Authorization", "Bearer malformed.jwt.value")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "trace-invalid-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "trace-invalid-1"));

        mockMvc.perform(get("/api/projects/20")
                        .header("Authorization", "Bearer " + disabledJwt))
                .andExpect(status().isUnauthorized());

        UserDetails ownerDetails = customUserDetailsService.loadUserByUsername("alice@codecollab.io");
        String expiredJwt = new JwtTokenProvider(TEST_SECRET, -1_000L)
                .generateToken(new UsernamePasswordAuthenticationToken(ownerDetails, null, ownerDetails.getAuthorities()));
        mockMvc.perform(get("/api/projects/20")
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Owner holds full project/file write access while active guest gets room-scoped read-only access and writes return 403")
    void testOwnerVsGuestAuthorizationAcrossFullFilterChain() throws Exception {
        // Owner can read and update direct project/file endpoints
        mockMvc.perform(get("/api/projects/20")
                        .header("Authorization", "Bearer " + ownerJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fileCount").value(1));

        when(fileRepository.save(any(FileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        mockMvc.perform(put("/api/files/5")
                        .header("Authorization", "Bearer " + ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new FileUpdateRequest("class Main { int x = 1; }"))))
                .andExpect(status().isOk());

        // Active room guest can fetch room metadata, project, and files via /api/rooms/{code}/*
        mockMvc.perform(get("/api/rooms/CC-123456")
                        .header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roomCode").value("CC-123456"));

        mockMvc.perform(get("/api/rooms/CC-123456/project")
                        .header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Owner Repo"));

        mockMvc.perform(get("/api/rooms/CC-123456/files")
                        .header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].fileName").value("Main.java"));

        // Guest is blocked (403) from direct project/file reads, all file writes, and closing the room
        mockMvc.perform(get("/api/projects/20").header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/files/5").header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/files/5")
                        .header("Authorization", "Bearer " + guestJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new FileUpdateRequest("hack"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/projects/20/files")
                        .header("Authorization", "Bearer " + guestJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                FileCreateRequest.builder().fileName("evil.py").filePath("/").build())))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/files/5").header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/rooms/CC-123456").header("Authorization", "Bearer " + guestJwt))
                .andExpect(status().isForbidden());

        // Unrelated outsider receives 403 on room metadata and room-scoped endpoints
        mockMvc.perform(get("/api/rooms/CC-123456").header("Authorization", "Bearer " + outsiderJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/rooms/CC-123456/project").header("Authorization", "Bearer " + outsiderJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/rooms/CC-123456/files").header("Authorization", "Bearer " + outsiderJwt))
                .andExpect(status().isForbidden());
    }
}
