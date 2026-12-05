package com.codecollab.controller;

import com.codecollab.dto.request.RoomCreateRequest;
import com.codecollab.dto.response.ApiResponse;
import com.codecollab.dto.response.CollaborationRoomResponse;
import com.codecollab.dto.response.FileResponse;
import com.codecollab.dto.response.ProjectResponse;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.RateLimiterService;
import com.codecollab.service.CollaborationRoomService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/rooms")
@Tag(name = "Collaboration Rooms", description = "Endpoints for creating and joining collaboration sessions")
public class CollaborationRoomController {

    private final CollaborationRoomService collaborationRoomService;
    private final RateLimiterService rateLimiterService;

    public CollaborationRoomController(CollaborationRoomService collaborationRoomService) {
        this(collaborationRoomService, null);
    }

    @Autowired
    public CollaborationRoomController(CollaborationRoomService collaborationRoomService,
                                       @Autowired(required = false) RateLimiterService rateLimiterService) {
        this.collaborationRoomService = collaborationRoomService;
        this.rateLimiterService = rateLimiterService;
    }

    @PostMapping
    @Operation(summary = "Create or get an active collaboration room for a project")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<CollaborationRoomResponse>> createRoom(
            @Valid @RequestBody RoomCreateRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        CollaborationRoomResponse response = collaborationRoomService.createOrGetRoom(
                request, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("Collaboration room created successfully", response));
    }

    @GetMapping("/{roomCode}")
    @Operation(summary = "Get collaboration room details by room code")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<CollaborationRoomResponse>> getRoomByCode(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails currentUser) {
        CollaborationRoomResponse response = collaborationRoomService.getRoomByCode(
                roomCode, CustomUserDetails.requireUserId(currentUser));
        return ResponseEntity.ok(ApiResponse.success("Collaboration room details fetched successfully", response));
    }

    @PostMapping("/{roomCode}/join")
    @Operation(summary = "Join an active collaboration room")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<CollaborationRoomResponse>> joinRoom(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null) {
            throw new UnauthorizedException("Authentication required to join collaboration room");
        }
        if (rateLimiterService != null && userDetails.getId() != null) {
            rateLimiterService.checkOrThrow(
                    "room:join:" + userDetails.getId(),
                    RateLimiterService.ROOM_JOIN_MAX_REQUESTS,
                    RateLimiterService.ROOM_JOIN_WINDOW_MS,
                    "Too many room join attempts. Please try again later."
            );
        }
        CollaborationRoomResponse response = collaborationRoomService.joinRoom(roomCode, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success("Joined collaboration room successfully", response));
    }

    @GetMapping("/{roomCode}/project")
    @Operation(summary = "Get the project associated with an active joined collaboration room")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<ProjectResponse>> getRoomProject(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null || userDetails.getId() == null) {
            throw new UnauthorizedException("Authentication required to view collaboration room project");
        }
        ProjectResponse response = collaborationRoomService.getRoomProject(roomCode, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success("Collaboration room project fetched successfully", response));
    }

    @GetMapping("/{roomCode}/files")
    @Operation(summary = "List files belonging to an active joined collaboration room's project")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<List<FileResponse>>> getRoomFiles(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null || userDetails.getId() == null) {
            throw new UnauthorizedException("Authentication required to view collaboration room files");
        }
        List<FileResponse> response = collaborationRoomService.getRoomFiles(roomCode, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success("Collaboration room files fetched successfully", response));
    }

    @PostMapping("/{roomCode}/leave")
    @Operation(summary = "Leave a collaboration room")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<Void>> leaveRoom(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null) {
            throw new UnauthorizedException("Authentication required to leave collaboration room");
        }
        collaborationRoomService.leaveRoom(roomCode, userDetails.getId());
        return ResponseEntity.ok(ApiResponse.success("Left collaboration room successfully", null));
    }

    @DeleteMapping("/{roomCode}")
    @Operation(summary = "Close a collaboration room")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<ApiResponse<Void>> closeRoom(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        collaborationRoomService.closeRoom(roomCode, CustomUserDetails.requireUserId(userDetails));
        return ResponseEntity.ok(ApiResponse.success("Collaboration room closed successfully", null));
    }
}
