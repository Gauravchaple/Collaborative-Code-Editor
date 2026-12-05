package com.codecollab.service;

import com.codecollab.dto.request.ProjectRequest;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.ResourceNotFoundException;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.service.impl.ProjectServiceImpl;
import com.codecollab.websocket.RoomClosedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private CollaborationRoomRepository collaborationRoomRepository;

    @Mock
    private CollaborationRoomMemberRepository collaborationRoomMemberRepository;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ProjectServiceImpl projectService;

    private User owner;
    private Project sampleProject;

    @BeforeEach
    void setUp() {
        owner = User.builder()
                .id(1L)
                .fullName("Alice")
                .email("alice@example.com")
                .role(Role.ROLE_USER)
                .build();

        sampleProject = Project.builder()
                .id(10L)
                .name("Data Structures")
                .description("Java DSA implementations")
                .owner(owner)
                .build();
    }

    @Test
    @DisplayName("Create project successfully")
    void testCreateProjectSuccess() {
        ProjectRequest request = ProjectRequest.builder()
                .name("Data Structures")
                .description("Java DSA implementations")
                .build();

        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(projectRepository.save(any(Project.class))).thenReturn(sampleProject);
        when(projectMapper.toResponse(sampleProject)).thenReturn(ProjectResponse.builder()
                .id(10L)
                .name("Data Structures")
                .description("Java DSA implementations")
                .ownerId(1L)
                .build());

        ProjectResponse response = projectService.createProject(request, 1L);

        assertNotNull(response);
        assertEquals("Data Structures", response.getName());
        assertEquals(1L, response.getOwnerId());
    }

    @Test
    @DisplayName("Get user projects")
    void testGetUserProjects() {
        when(projectRepository.findByOwnerIdOrderByUpdatedAtDesc(1L)).thenReturn(List.of(sampleProject));
        when(projectMapper.toResponse(sampleProject)).thenReturn(ProjectResponse.builder()
                .id(10L)
                .name("Data Structures")
                .build());

        List<ProjectResponse> projects = projectService.getUserProjects(1L);

        assertEquals(1, projects.size());
        assertEquals("Data Structures", projects.get(0).getName());
    }

    @Test
    @DisplayName("Get project by ID succeeds for owner")
    void testGetProjectByIdSuccess() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(projectMapper.toResponse(sampleProject)).thenReturn(ProjectResponse.builder()
                .id(10L)
                .name("Data Structures")
                .build());

        ProjectResponse response = projectService.getProjectById(10L, 1L);

        assertNotNull(response);
        assertEquals(10L, response.getId());
    }

    @Test
    @DisplayName("Get project by ID fails for unauthorized user")
    void testGetProjectByIdUnauthorized() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));

        assertThrows(ForbiddenException.class, () -> projectService.getProjectById(10L, 999L));
        verifyNoInteractions(collaborationRoomRepository);
    }

    @Test
    @DisplayName("Active collaboration room alone does not grant non-owner access to project")
    void testActiveRoomDoesNotGrantNonOwnerAccess() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));

        assertFalse(projectService.hasAccessToProject(10L, 999L));
        assertThrows(ForbiddenException.class, () -> projectService.getProjectById(10L, 999L));
        verifyNoInteractions(collaborationRoomRepository);
    }

    @Test
    @DisplayName("Project owner is authorized via hasAccessToProject")
    void testOwnerHasAccessToProject() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));

        assertTrue(projectService.hasAccessToProject(10L, 1L));
    }

    @Test
    @DisplayName("Null userId is denied access without hitting repository")
    void testNullUserDeniedAccess() {
        assertFalse(projectService.hasAccessToProject(10L, null));
        verifyNoInteractions(projectRepository);
    }

    @Test
    @DisplayName("Nonexistent project ID throws ResourceNotFoundException")
    void testGetNonexistentProjectThrows() {
        when(projectRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> projectService.getProjectById(999L, 1L));
    }

    @Test
    @DisplayName("Delete project deletes room memberships before rooms and project, and emits RoomClosedEvent")
    void testDeleteProjectSuccess() {
        CollaborationRoom activeRoom = CollaborationRoom.builder()
                .id(50L)
                .roomCode("CC-123456")
                .project(sampleProject)
                .createdBy(owner)
                .active(true)
                .build();
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));
        when(collaborationRoomRepository.findByProjectIdAndActiveTrueOrderByCreatedAtDesc(10L))
                .thenReturn(List.of(activeRoom));

        projectService.deleteProject(10L, 1L);

        InOrder inOrder = inOrder(collaborationRoomMemberRepository, collaborationRoomRepository, projectRepository);
        inOrder.verify(collaborationRoomMemberRepository).deleteByProjectId(10L);
        inOrder.verify(collaborationRoomRepository).deleteByProjectId(10L);
        inOrder.verify(projectRepository).delete(sampleProject);
        verify(eventPublisher).publishEvent(new RoomClosedEvent("CC-123456"));
    }

    @Test
    @DisplayName("Delete project by non-owner throws ForbiddenException")
    void testDeleteProjectForbidden() {
        when(projectRepository.findById(10L)).thenReturn(Optional.of(sampleProject));

        assertThrows(ForbiddenException.class, () -> projectService.deleteProject(10L, 2L));
        verify(projectRepository, never()).delete(any());
    }
}
