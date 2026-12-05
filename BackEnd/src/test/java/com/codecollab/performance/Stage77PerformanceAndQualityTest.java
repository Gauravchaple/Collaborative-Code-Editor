package com.codecollab.performance;

import com.codecollab.CodeCollabApplication;
import com.codecollab.controller.CollaborationRoomController;
import com.codecollab.controller.FileController;
import com.codecollab.controller.ProjectController;
import com.codecollab.controller.UserController;
import com.codecollab.dto.request.RoomCreateRequest;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.GlobalExceptionHandler;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.service.AuthService;
import com.codecollab.service.CollaborationRoomService;
import com.codecollab.service.FileService;
import com.codecollab.service.ProjectService;
import com.codecollab.service.impl.ProjectServiceImpl;
import com.codecollab.websocket.StompDestinationPolicy;
import com.codecollab.websocket.WebSocketRoomAuthorizationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Stage77PerformanceAndQualityTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("AUD-17: ProjectServiceImpl.getUserProjects batches file counts in one projection query without N+1 LOB loads")
    void testGetUserProjectsBatchesCountsWithoutNPlusOne() {
        ProjectRepository projectRepository = mock(ProjectRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        CollaborationRoomRepository roomRepository = mock(CollaborationRoomRepository.class);
        CollaborationRoomMemberRepository roomMemberRepository = mock(CollaborationRoomMemberRepository.class);
        FileRepository fileRepository = mock(FileRepository.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ProjectMapper projectMapper = new ProjectMapper(fileRepository);

        ProjectServiceImpl projectService = new ProjectServiceImpl(
                projectRepository,
                userRepository,
                roomRepository,
                roomMemberRepository,
                projectMapper,
                eventPublisher,
                fileRepository
        );

        User owner = User.builder().id(1L).fullName("Alice").email("alice@codecollab.io").role(Role.ROLE_USER).build();
        Project p1 = spy(Project.builder().id(10L).name("One").owner(owner).files(null).build());
        Project p2 = spy(Project.builder().id(11L).name("Two").owner(owner).files(null).build());

        when(projectRepository.findByOwnerIdOrderByUpdatedAtDesc(1L)).thenReturn(List.of(p1, p2));
        when(fileRepository.countFilesByProjectIds(List.of(10L, 11L))).thenReturn(List.of(
                projection(10L, 4L),
                projection(11L, 7L)
        ));

        List<ProjectResponse> results = projectService.getUserProjects(1L);

        assertEquals(2, results.size());
        assertEquals(4, results.get(0).getFileCount());
        assertEquals(7, results.get(1).getFileCount());
        verify(fileRepository, times(1)).countFilesByProjectIds(List.of(10L, 11L));
        verify(fileRepository, never()).countByProjectId(any());
        verify(p1, never()).getFiles();
        verify(p2, never()).getFiles();
    }

    @Test
    @DisplayName("AUD-17: WebSocketRoomAuthorizationService uses existsByIdAndProjectId instead of loading FileEntity LOBs")
    void testWebSocketFileCheckUsesExistenceQuery() {
        CollaborationRoomMemberRepository memberRepo = mock(CollaborationRoomMemberRepository.class);
        CollaborationRoomRepository roomRepo = mock(CollaborationRoomRepository.class);
        FileRepository fileRepo = mock(FileRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        WebSocketRoomAuthorizationService authService = new WebSocketRoomAuthorizationService(
                memberRepo, new StompDestinationPolicy(), roomRepo, fileRepo, userRepo
        );

        Project project = Project.builder().id(20L).name("Proj").build();
        CollaborationRoom room = CollaborationRoom.builder().id(50L).roomCode("CC-PERF01").project(project).active(true).build();
        when(roomRepo.findByRoomCode("CC-PERF01")).thenReturn(Optional.of(room));
        when(fileRepo.existsByIdAndProjectId(5L, 20L)).thenReturn(true);

        authService.requireFileInRoomProject("CC-PERF01", 5L);

        verify(fileRepo).existsByIdAndProjectId(5L, 20L);
        verify(fileRepo, never()).findByIdAndProjectId(any(), any());
    }

    @Test
    @DisplayName("AUD-17: Controllers reject null @AuthenticationPrincipal cleanly with 401 instead of NullPointerException")
    void testControllerNullPrincipalGuards() throws Exception {
        assertThrows(UnauthorizedException.class, () -> CustomUserDetails.requireUserId(null));

        ProjectService projectService = mock(ProjectService.class);
        FileService fileService = mock(FileService.class);
        AuthService authService = mock(AuthService.class);
        CollaborationRoomService roomService = mock(CollaborationRoomService.class);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                        new ProjectController(projectService),
                        new FileController(fileService),
                        new UserController(authService),
                        new CollaborationRoomController(roomService)
                )
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/projects")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/files/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rooms/CC-123456")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/rooms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(RoomCreateRequest.builder().projectId(1L).build())))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(projectService, fileService, authService, roomService);
    }

    @Test
    @DisplayName("AUD-17: Unused ModelMapper bean and dependency are removed cleanly")
    void testModelMapperBeanRemoved() {
        assertThrows(NoSuchMethodException.class, () -> CodeCollabApplication.class.getDeclaredMethod("modelMapper"));
    }

    private FileRepository.ProjectFileCountProjection projection(Long projectId, long count) {
        return new FileRepository.ProjectFileCountProjection() {
            @Override
            public Long getProjectId() {
                return projectId;
            }

            @Override
            public long getFileCount() {
                return count;
            }
        };
    }
}
