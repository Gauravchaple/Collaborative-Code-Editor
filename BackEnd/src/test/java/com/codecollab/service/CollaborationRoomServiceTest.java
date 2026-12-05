package com.codecollab.service;

import com.codecollab.dto.request.RoomCreateRequest;
import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.CollaborationRoomMember;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.ResourceNotFoundException;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.mapper.FileMapper;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.mapper.RoomMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.service.impl.CollaborationRoomServiceImpl;
import com.codecollab.websocket.RoomClosedEvent;
import com.codecollab.websocket.RoomMemberRevokedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CollaborationRoomServiceTest {

    @Mock
    private CollaborationRoomRepository roomRepository;

    @Mock
    private CollaborationRoomMemberRepository roomMemberRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private FileRepository fileRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoomMapper roomMapper;

    @Mock
    private ProjectMapper projectMapper;

    @Mock
    private FileMapper fileMapper;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private CollaborationRoomServiceImpl roomService;

    private User owner;
    private User collaborator;
    private Project project;
    private CollaborationRoom room;

    @BeforeEach
    void setUp() {
        owner = User.builder().id(1L).fullName("Bob").email("bob@example.com").role(Role.ROLE_USER).build();
        collaborator = User.builder().id(2L).fullName("Carol").email("carol@example.com").role(Role.ROLE_USER).build();
        project = Project.builder().id(20L).name("Algo Project").owner(owner).build();
        room = CollaborationRoom.builder()
                .id(50L)
                .roomCode("CC-123456")
                .project(project)
                .createdBy(owner)
                .active(true)
                .build();
    }

    @Test
    @DisplayName("Create room successfully")
    void testCreateRoomSuccess() {
        RoomCreateRequest request = RoomCreateRequest.builder().projectId(20L).build();

        when(projectRepository.findById(20L)).thenReturn(Optional.of(project));
        when(userRepository.findById(1L)).thenReturn(Optional.of(owner));
        when(roomRepository.findByProjectIdAndActiveTrueOrderByCreatedAtDesc(20L)).thenReturn(Collections.emptyList());
        when(roomRepository.save(any(CollaborationRoom.class))).thenReturn(room);
        when(roomMapper.toResponse(room)).thenReturn(CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .projectId(20L)
                .active(true)
                .build());

        CollaborationRoomResponse response = roomService.createOrGetRoom(request, 1L);

        assertNotNull(response);
        assertEquals("CC-123456", response.getRoomCode());
        assertTrue(response.isActive());
    }

    @Test
    @DisplayName("Create room fails when non-owner requests it")
    void testCreateRoomNonOwner() {
        RoomCreateRequest request = RoomCreateRequest.builder().projectId(20L).build();

        when(projectRepository.findById(20L)).thenReturn(Optional.of(project));
        when(userRepository.findById(99L)).thenReturn(Optional.of(User.builder().id(99L).build()));

        assertThrows(ForbiddenException.class, () -> roomService.createOrGetRoom(request, 99L));
    }

    @Test
    @DisplayName("Get room by code succeeds for project owner and active member, rejects unrelated users")
    void testGetRoomByCodeSuccessAndAuthorization() {
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 99L))
                .thenReturn(false);
        when(roomMapper.toResponse(room)).thenReturn(CollaborationRoomResponse.builder()
                .roomCode("CC-123456")
                .active(true)
                .build());

        CollaborationRoomResponse ownerResponse = roomService.getRoomByCode("CC-123456", 1L);
        assertNotNull(ownerResponse);
        assertEquals("CC-123456", ownerResponse.getRoomCode());

        CollaborationRoomResponse memberResponse = roomService.getRoomByCode("CC-123456", 2L);
        assertNotNull(memberResponse);
        assertEquals("CC-123456", memberResponse.getRoomCode());

        assertThrows(ForbiddenException.class, () -> roomService.getRoomByCode("CC-123456", 99L));
    }

    @Test
    @DisplayName("Get room by code throws ResourceNotFoundException when room inactive")
    void testGetInactiveRoomThrows() {
        room.setActive(false);
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));

        assertThrows(ResourceNotFoundException.class, () -> roomService.getRoomByCode("CC-123456", 1L));
    }

    @Test
    @DisplayName("Authenticated user can join an active collaboration room")
    void testJoinActiveRoomSuccess() {
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(userRepository.findById(2L)).thenReturn(Optional.of(collaborator));
        when(roomMemberRepository.findByRoomIdAndUserId(50L, 2L)).thenReturn(Optional.empty());
        when(roomMapper.toResponse(room)).thenReturn(CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .projectId(20L)
                .active(true)
                .build());

        CollaborationRoomResponse response = roomService.joinRoom("cc-123456", 2L);

        assertNotNull(response);
        assertEquals("CC-123456", response.getRoomCode());

        ArgumentCaptor<CollaborationRoomMember> captor = ArgumentCaptor.forClass(CollaborationRoomMember.class);
        verify(roomMemberRepository).save(captor.capture());
        assertEquals(50L, captor.getValue().getRoom().getId());
        assertEquals(2L, captor.getValue().getUser().getId());
        assertTrue(captor.getValue().isActive());
    }

    @Test
    @DisplayName("Joining nonexistent room fails with ResourceNotFoundException")
    void testJoinNonexistentRoomFails() {
        when(roomRepository.findByRoomCode("CC-NONE99")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> roomService.joinRoom("CC-NONE99", 2L));
        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Joining inactive room is rejected with BadRequestException")
    void testJoinInactiveRoomRejected() {
        room.setActive(false);
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));

        assertThrows(BadRequestException.class, () -> roomService.joinRoom("CC-123456", 2L));
        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Repeated join does not create duplicate membership records")
    void testRepeatedJoinIsIdempotent() {
        CollaborationRoomMember existing = CollaborationRoomMember.builder()
                .id(200L)
                .room(room)
                .user(collaborator)
                .active(true)
                .build();

        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(userRepository.findById(2L)).thenReturn(Optional.of(collaborator));
        when(roomMemberRepository.findByRoomIdAndUserId(50L, 2L)).thenReturn(Optional.of(existing));
        when(roomMapper.toResponse(room)).thenReturn(CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .active(true)
                .build());

        CollaborationRoomResponse response = roomService.joinRoom("CC-123456", 2L);

        assertNotNull(response);
        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rejoining after leaving reactivates existing membership without creating duplicate")
    void testRejoinAfterLeaveReactivatesMembership() {
        CollaborationRoomMember inactiveExisting = CollaborationRoomMember.builder()
                .id(200L)
                .room(room)
                .user(collaborator)
                .active(false)
                .build();

        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(userRepository.findById(2L)).thenReturn(Optional.of(collaborator));
        when(roomMemberRepository.findByRoomIdAndUserId(50L, 2L)).thenReturn(Optional.of(inactiveExisting));
        when(roomMapper.toResponse(room)).thenReturn(CollaborationRoomResponse.builder()
                .id(50L)
                .roomCode("CC-123456")
                .active(true)
                .build());

        roomService.joinRoom("CC-123456", 2L);

        assertTrue(inactiveExisting.isActive());
        verify(roomMemberRepository).save(inactiveExisting);
    }

    @Test
    @DisplayName("Unauthenticated join without userId fails with UnauthorizedException")
    void testJoinWithoutUserFails() {
        assertThrows(UnauthorizedException.class, () -> roomService.joinRoom("CC-123456", null));
        verifyNoInteractions(roomRepository, roomMemberRepository);
    }

    @Test
    @DisplayName("User can leave their own membership in a room")
    void testLeaveOwnMembershipSuccess() {
        CollaborationRoomMember member = CollaborationRoomMember.builder()
                .id(200L)
                .room(room)
                .user(collaborator)
                .active(true)
                .build();

        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.findByRoomIdAndUserId(50L, 2L)).thenReturn(Optional.of(member));

        roomService.leaveRoom("CC-123456", 2L);

        assertFalse(member.isActive());
        verify(roomMemberRepository).save(member);
        verify(eventPublisher).publishEvent(new RoomMemberRevokedEvent("CC-123456", 2L));
    }

    @Test
    @DisplayName("User leaving only queries their own userId and cannot deactivate another user's membership")
    void testUserCannotLeaveAnotherUsersMembership() {
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.findByRoomIdAndUserId(50L, 99L)).thenReturn(Optional.empty());

        roomService.leaveRoom("CC-123456", 99L);

        verify(roomMemberRepository).findByRoomIdAndUserId(50L, 99L);
        verify(roomMemberRepository, never()).findByRoomIdAndUserId(50L, 2L);
        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Leaving nonexistent room fails with ResourceNotFoundException")
    void testLeaveNonexistentRoomFails() {
        when(roomRepository.findByRoomCode("CC-NONE99")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> roomService.leaveRoom("CC-NONE99", 2L));
        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Closing room deactivates all room memberships")
    void testCloseRoomDeactivatesMemberships() {
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));

        roomService.closeRoom("CC-123456", 1L);

        assertFalse(room.isActive());
        verify(roomRepository).save(room);
        verify(roomMemberRepository).deactivateAllByRoomId(50L);
        verify(eventPublisher).publishEvent(new RoomClosedEvent("CC-123456"));
    }

    @Test
    @DisplayName("Owner who joined room can load room-scoped project")
    void testGetRoomProjectOwnerSuccess() {
        ProjectResponse expected = ProjectResponse.builder().id(20L).name("Algo Project").ownerId(1L).build();
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(projectMapper.toResponse(project)).thenReturn(expected);

        ProjectResponse result = roomService.getRoomProject("cc-123456", 1L);

        assertEquals(20L, result.getId());
        assertEquals("Algo Project", result.getName());
    }

    @Test
    @DisplayName("Active non-owner guest can read room project and files resolved strictly via room's project")
    void testGetRoomProjectAndFilesActiveGuestSuccess() {
        FileEntity fileEntity = FileEntity.builder()
                .id(301L)
                .fileName("Main.java")
                .filePath("/Main.java")
                .content("class Main {}")
                .language("java")
                .isDirectory(false)
                .project(project)
                .build();
        ProjectResponse expectedProject = ProjectResponse.builder().id(20L).name("Algo Project").ownerId(1L).build();
        FileResponse expectedFile = FileResponse.builder().id(301L).fileName("Main.java").projectId(20L).build();

        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);
        when(projectMapper.toResponse(project)).thenReturn(expectedProject);
        when(fileRepository.findByProjectIdOrderByFilePathAsc(20L)).thenReturn(List.of(fileEntity));
        when(fileMapper.toResponse(fileEntity)).thenReturn(expectedFile);

        ProjectResponse projectRes = roomService.getRoomProject("cc-123456", 2L);
        List<FileResponse> filesRes = roomService.getRoomFiles("cc-123456", 2L);

        assertEquals(20L, projectRes.getId());
        assertEquals(1, filesRes.size());
        assertEquals("Main.java", filesRes.get(0).getFileName());
        verify(fileRepository).findByProjectIdOrderByFilePathAsc(20L);
    }

    @Test
    @DisplayName("Non-member or inactive member is rejected from room-scoped project and files with ForbiddenException")
    void testGetRoomProjectAndFilesNonMemberOrInactiveForbidden() {
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 99L))
                .thenReturn(false);

        assertThrows(ForbiddenException.class, () -> roomService.getRoomProject("CC-123456", 99L));
        assertThrows(ForbiddenException.class, () -> roomService.getRoomFiles("CC-123456", 99L));
        verifyNoInteractions(fileRepository, projectMapper, fileMapper);
    }

    @Test
    @DisplayName("Guest joined to one room cannot access another room's project or files")
    void testGuestCannotAccessAnotherRoomsProject() {
        Project otherProject = Project.builder().id(999L).name("Secret Project").owner(owner).build();
        CollaborationRoom otherRoom = CollaborationRoom.builder()
                .id(88L)
                .roomCode("CC-OTHER9")
                .project(otherProject)
                .createdBy(owner)
                .active(true)
                .build();

        when(roomRepository.findByRoomCode("CC-OTHER9")).thenReturn(Optional.of(otherRoom));
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-OTHER9", 2L))
                .thenReturn(false);

        assertThrows(ForbiddenException.class, () -> roomService.getRoomProject("CC-OTHER9", 2L));
        assertThrows(ForbiddenException.class, () -> roomService.getRoomFiles("CC-OTHER9", 2L));
        verifyNoInteractions(fileRepository, projectMapper, fileMapper);
    }

    @Test
    @DisplayName("Closed room rejects project and files reads")
    void testClosedRoomRejectedForProjectAndFiles() {
        room.setActive(false);
        when(roomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));

        assertThrows(ForbiddenException.class, () -> roomService.getRoomProject("CC-123456", 2L));
        assertThrows(ForbiddenException.class, () -> roomService.getRoomFiles("CC-123456", 2L));
        verifyNoInteractions(fileRepository, projectMapper, fileMapper);
    }

    @Test
    @DisplayName("Unauthenticated room project and files reads throw UnauthorizedException")
    void testUnauthenticatedRoomProjectAndFilesRejected() {
        assertThrows(UnauthorizedException.class, () -> roomService.getRoomProject("CC-123456", null));
        assertThrows(UnauthorizedException.class, () -> roomService.getRoomFiles("CC-123456", null));
        verifyNoInteractions(roomRepository, roomMemberRepository, fileRepository);
    }
}
