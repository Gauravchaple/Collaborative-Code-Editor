package com.codecollab.service.impl;

import com.codecollab.dto.request.RoomCreateRequest;
import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.CollaborationRoomMember;
import com.codecollab.entity.Project;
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
import com.codecollab.service.CollaborationRoomService;
import com.codecollab.websocket.RoomClosedEvent;
import com.codecollab.websocket.RoomMemberRevokedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class CollaborationRoomServiceImpl implements CollaborationRoomService {

    private final CollaborationRoomRepository collaborationRoomRepository;
    private final CollaborationRoomMemberRepository collaborationRoomMemberRepository;
    private final ProjectRepository projectRepository;
    private final FileRepository fileRepository;
    private final UserRepository userRepository;
    private final RoomMapper roomMapper;
    private final ProjectMapper projectMapper;
    private final FileMapper fileMapper;
    private final ApplicationEventPublisher eventPublisher;

    private static final String CHAR_POOL = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Override
    @Transactional
    public CollaborationRoomResponse createOrGetRoom(RoomCreateRequest request, Long userId) {
        Project project = projectRepository.findById(request.getProjectId())
                .orElseThrow(() -> new ResourceNotFoundException("Project", "id", request.getProjectId()));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        if (!project.getOwner().getId().equals(userId)) {
            throw new ForbiddenException("Only project owners can create a collaboration room");
        }

        List<CollaborationRoom> activeRooms = collaborationRoomRepository
                .findByProjectIdAndActiveTrueOrderByCreatedAtDesc(request.getProjectId());

        if (!activeRooms.isEmpty()) {
            CollaborationRoom latest = activeRooms.get(0);
            // Self-healing: if multiple duplicate active rooms were previously created,
            // deactivate all older ones so the database stays clean.
            if (activeRooms.size() > 1) {
                for (int i = 1; i < activeRooms.size(); i++) {
                    CollaborationRoom duplicate = activeRooms.get(i);
                    duplicate.setActive(false);
                    collaborationRoomRepository.save(duplicate);
                }
            }
            return roomMapper.toResponse(latest);
        }

        String roomCode = generateUniqueRoomCode();

        CollaborationRoom room = CollaborationRoom.builder()
                .roomCode(roomCode)
                .project(project)
                .createdBy(user)
                .active(true)
                .build();

        CollaborationRoom saved = collaborationRoomRepository.save(room);
        log.info("Created new collaboration room: {} for project id: {}", roomCode, project.getId());
        return roomMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public CollaborationRoomResponse getRoomByCode(String roomCode, Long userId) {
        if (userId == null) {
            throw new UnauthorizedException("Authentication is required to access collaboration room metadata");
        }
        if (roomCode == null || roomCode.isBlank()) {
            throw new BadRequestException("Room code is required");
        }

        String normalizedCode = roomCode.trim().toUpperCase(Locale.ROOT);
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("Collaboration Room", "code", roomCode));

        if (!room.isActive()) {
            throw new ResourceNotFoundException("Collaboration room is no longer active");
        }

        boolean isProjectOwner = room.getProject() != null
                && room.getProject().getOwner() != null
                && userId.equals(room.getProject().getOwner().getId());

        if (!isProjectOwner && !collaborationRoomMemberRepository
                .existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(normalizedCode, userId)) {
            throw new ForbiddenException("Forbidden: Active room membership or project ownership required");
        }

        return roomMapper.toResponse(room);
    }

    @Override
    @Transactional
    public CollaborationRoomResponse joinRoom(String roomCode, Long userId) {
        if (userId == null) {
            throw new UnauthorizedException("Authentication is required to join a collaboration room");
        }
        if (roomCode == null || roomCode.isBlank()) {
            throw new BadRequestException("Room code is required");
        }

        String normalizedCode = roomCode.trim().toUpperCase();
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("Collaboration Room", "code", roomCode));

        if (!room.isActive()) {
            throw new BadRequestException("Collaboration room is no longer active");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Optional<CollaborationRoomMember> existingMember =
                collaborationRoomMemberRepository.findByRoomIdAndUserId(room.getId(), userId);

        if (existingMember.isPresent()) {
            CollaborationRoomMember member = existingMember.get();
            if (!member.isActive()) {
                member.setActive(true);
                collaborationRoomMemberRepository.save(member);
                log.info("User {} rejoined collaboration room {}", userId, normalizedCode);
            }
        } else {
            CollaborationRoomMember member = CollaborationRoomMember.builder()
                    .room(room)
                    .user(user)
                    .active(true)
                    .build();
            collaborationRoomMemberRepository.save(member);
            log.info("User {} joined collaboration room {}", userId, normalizedCode);
        }

        return roomMapper.toResponse(room);
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectResponse getRoomProject(String roomCode, Long userId) {
        CollaborationRoom room = requireAuthorizedActiveRoom(roomCode, userId);
        return projectMapper.toResponse(room.getProject());
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileResponse> getRoomFiles(String roomCode, Long userId) {
        CollaborationRoom room = requireAuthorizedActiveRoom(roomCode, userId);
        Long projectId = room.getProject().getId();
        return fileRepository.findByProjectIdOrderByFilePathAsc(projectId)
                .stream()
                .map(fileMapper::toResponse)
                .collect(Collectors.toList());
    }

    private CollaborationRoom requireAuthorizedActiveRoom(String roomCode, Long userId) {
        if (userId == null) {
            throw new UnauthorizedException("Authentication is required to access collaboration room resources");
        }
        if (roomCode == null || roomCode.isBlank()) {
            throw new BadRequestException("Room code is required");
        }

        String normalizedCode = roomCode.trim().toUpperCase(Locale.ROOT);
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("Collaboration Room", "code", roomCode));

        if (!room.isActive()) {
            throw new ForbiddenException("Forbidden: Collaboration room is no longer active");
        }

        boolean isActiveMember = collaborationRoomMemberRepository
                .existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(normalizedCode, userId);
        if (!isActiveMember) {
            throw new ForbiddenException("Forbidden: Active room membership required");
        }

        if (room.getProject() == null) {
            throw new ResourceNotFoundException("Project for collaboration room not found");
        }

        return room;
    }

    @Override
    @Transactional
    public void leaveRoom(String roomCode, Long userId) {
        if (userId == null) {
            throw new UnauthorizedException("Authentication is required to leave a collaboration room");
        }
        if (roomCode == null || roomCode.isBlank()) {
            throw new BadRequestException("Room code is required");
        }

        String normalizedCode = roomCode.trim().toUpperCase();
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(normalizedCode)
                .orElseThrow(() -> new ResourceNotFoundException("Collaboration Room", "code", roomCode));

        collaborationRoomMemberRepository.findByRoomIdAndUserId(room.getId(), userId)
                .ifPresent(member -> {
                    if (member.isActive()) {
                        member.setActive(false);
                        collaborationRoomMemberRepository.save(member);
                        if (eventPublisher != null) {
                            eventPublisher.publishEvent(new RoomMemberRevokedEvent(room.getRoomCode(), userId));
                        }
                        log.info("User {} left collaboration room {}", userId, normalizedCode);
                    }
                });
    }

    @Override
    @Transactional
    public void closeRoom(String roomCode, Long userId) {
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(roomCode.trim().toUpperCase())
                .orElseThrow(() -> new ResourceNotFoundException("Collaboration Room", "code", roomCode));

        if (!room.getCreatedBy().getId().equals(userId) && !room.getProject().getOwner().getId().equals(userId)) {
            throw new ForbiddenException("Only the room creator or project owner can close this room");
        }

        room.setActive(false);
        collaborationRoomRepository.save(room);
        collaborationRoomMemberRepository.deactivateAllByRoomId(room.getId());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new RoomClosedEvent(room.getRoomCode()));
        }
        log.info("Closed collaboration room: {} by user id: {}", roomCode, userId);
    }

    private String generateUniqueRoomCode() {
        String code;
        do {
            StringBuilder sb = new StringBuilder("CC-");
            for (int i = 0; i < 6; i++) {
                sb.append(CHAR_POOL.charAt(RANDOM.nextInt(CHAR_POOL.length())));
            }
            code = sb.toString();
        } while (collaborationRoomRepository.existsByRoomCode(code));
        return code;
    }
}
