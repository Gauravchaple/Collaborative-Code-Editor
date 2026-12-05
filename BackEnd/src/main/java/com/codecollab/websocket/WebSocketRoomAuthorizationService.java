package com.codecollab.websocket;

import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.User;
import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.security.CustomUserDetails;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.security.Principal;
import java.util.Optional;

/**
 * Shared authorization helper for WebSocket/STOMP frames and collaboration endpoints.
 * Derives identity strictly from the authenticated Principal and checks active persistent room membership.
 */
@Service
public class WebSocketRoomAuthorizationService {

    private final CollaborationRoomMemberRepository collaborationRoomMemberRepository;
    private final StompDestinationPolicy destinationPolicy;
    private final CollaborationRoomRepository collaborationRoomRepository;
    private final FileRepository fileRepository;
    private final UserRepository userRepository;

    public WebSocketRoomAuthorizationService(
            CollaborationRoomMemberRepository collaborationRoomMemberRepository,
            StompDestinationPolicy destinationPolicy) {
        this(collaborationRoomMemberRepository, destinationPolicy, null, null, null);
    }

    @Autowired
    public WebSocketRoomAuthorizationService(
            CollaborationRoomMemberRepository collaborationRoomMemberRepository,
            StompDestinationPolicy destinationPolicy,
            @Autowired(required = false) CollaborationRoomRepository collaborationRoomRepository,
            @Autowired(required = false) FileRepository fileRepository,
            @Autowired(required = false) UserRepository userRepository) {
        this.collaborationRoomMemberRepository = collaborationRoomMemberRepository;
        this.destinationPolicy = destinationPolicy;
        this.collaborationRoomRepository = collaborationRoomRepository;
        this.fileRepository = fileRepository;
        this.userRepository = userRepository;
    }

    public CustomUserDetails requireAuthenticatedUser(Principal principal) {
        if (!(principal instanceof Authentication authentication) || !authentication.isAuthenticated()) {
            throw new UnauthorizedException("Unauthorized: Authentication required");
        }
        Object innerPrincipal = authentication.getPrincipal();
        if (!(innerPrincipal instanceof CustomUserDetails userDetails) || userDetails.getId() == null) {
            throw new UnauthorizedException("Unauthorized: Invalid user principal");
        }
        return userDetails;
    }

    public String requireNormalizedRoomCode(String roomCode) {
        return destinationPolicy.validateAndNormalizeRoomCode(roomCode);
    }

    public boolean isActiveRoomMember(String normalizedRoomCode, Long userId) {
        if (normalizedRoomCode == null || userId == null) {
            return false;
        }
        return collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                normalizedRoomCode,
                userId
        );
    }

    public void requireActiveRoomMember(String normalizedRoomCode, Long userId) {
        if (!isActiveRoomMember(normalizedRoomCode, userId)) {
            throw new ForbiddenException("Forbidden: Active room membership required");
        }
    }

    public void requireFileInRoomProject(String normalizedRoomCode, Long fileId) {
        if (fileId == null || fileId <= 0) {
            throw new BadRequestException("Valid fileId is required");
        }
        if (collaborationRoomRepository == null || fileRepository == null) {
            return;
        }
        CollaborationRoom room = collaborationRoomRepository.findByRoomCode(normalizedRoomCode)
                .orElseThrow(() -> new ForbiddenException("Forbidden: Collaboration room not found or inactive"));
        if (!room.isActive() || room.getProject() == null || room.getProject().getId() == null) {
            throw new ForbiddenException("Forbidden: Collaboration room project is unavailable");
        }
        if (!fileRepository.existsByIdAndProjectId(fileId, room.getProject().getId())) {
            throw new ForbiddenException("Forbidden: File does not belong to this collaboration room's project");
        }
    }

    public String resolveTargetPrincipalName(Long targetUserId, CollaborationSessionService sessionService) {
        if (targetUserId == null) {
            throw new BadRequestException("Target participant ID is required");
        }
        if (sessionService != null) {
            Optional<String> cached = sessionService.getUserPrincipalName(targetUserId);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        if (userRepository != null) {
            Optional<String> fromDb = userRepository.findById(targetUserId)
                    .map(User::getEmail)
                    .filter(StringUtils::hasText);
            if (fromDb.isPresent()) {
                if (sessionService != null) {
                    sessionService.registerUserPrincipal(targetUserId, fromDb.get());
                }
                return fromDb.get();
            }
        }
        return String.valueOf(targetUserId);
    }
}
