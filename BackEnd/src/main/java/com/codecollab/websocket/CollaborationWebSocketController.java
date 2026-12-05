package com.codecollab.websocket;

import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.RateLimiterService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;

import java.security.Principal;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Controller
@Slf4j
public class CollaborationWebSocketController {

    static final int MAX_CHAT_MESSAGE_LENGTH = 4_000;
    static final int MAX_CODE_CONTENT_LENGTH = 512_000;
    static final int MAX_SDP_LENGTH = 65_536;
    static final int MAX_CANDIDATE_LENGTH = 8_192;
    static final int MAX_LINE_NUMBER = 1_000_000;
    static final int MAX_COLUMN = 100_000;

    private static final Set<CodeSyncMessage.SyncType> ALLOWED_CODE_SYNC_TYPES = EnumSet.of(
            CodeSyncMessage.SyncType.CODE_CHANGE,
            CodeSyncMessage.SyncType.FILE_SELECT
    );

    private static final Set<CallSignalingMessage.SignalType> ALLOWED_CLIENT_SIGNAL_TYPES = EnumSet.of(
            CallSignalingMessage.SignalType.OFFER,
            CallSignalingMessage.SignalType.ANSWER,
            CallSignalingMessage.SignalType.ICE_CANDIDATE,
            CallSignalingMessage.SignalType.MEDIA_STATE_CHANGED
    );

    private static final Set<CallSignalingMessage.SignalType> DIRECTED_SIGNAL_TYPES = EnumSet.of(
            CallSignalingMessage.SignalType.OFFER,
            CallSignalingMessage.SignalType.ANSWER,
            CallSignalingMessage.SignalType.ICE_CANDIDATE
    );

    private final SimpMessagingTemplate messagingTemplate;
    private final CollaborationSessionService sessionService;
    private final WebSocketRoomAuthorizationService roomAuthorizationService;
    private final RateLimiterService rateLimiterService;

    public CollaborationWebSocketController(SimpMessagingTemplate messagingTemplate,
                                            CollaborationSessionService sessionService,
                                            WebSocketRoomAuthorizationService roomAuthorizationService) {
        this(messagingTemplate, sessionService, roomAuthorizationService, null);
    }

    @Autowired
    public CollaborationWebSocketController(SimpMessagingTemplate messagingTemplate,
                                            CollaborationSessionService sessionService,
                                            WebSocketRoomAuthorizationService roomAuthorizationService,
                                            @Autowired(required = false) RateLimiterService rateLimiterService) {
        this.messagingTemplate = messagingTemplate;
        this.sessionService = sessionService;
        this.roomAuthorizationService = roomAuthorizationService;
        this.rateLimiterService = rateLimiterService;
    }

    @MessageMapping("/room/{roomCode}/chat")
    public void sendChatMessage(@DestinationVariable String roomCode,
                                @Payload(required = false) ChatMessage message,
                                Principal principal) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:chat:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_CHAT_MAX_REQUESTS,
                RateLimiterService.STOMP_CHAT_WINDOW_MS,
                "Too many chat messages sent. Please slow down."
        );

        if (message == null || !StringUtils.hasText(message.getContent())) {
            throw new BadRequestException("Chat message content is required");
        }
        if (message.getContent().length() > MAX_CHAT_MESSAGE_LENGTH) {
            throw new BadRequestException("Chat message exceeds maximum allowed length");
        }
        validatePayloadRoomMatch(normalizedRoomCode, message.getRoomCode());

        String displayName = resolveDisplayName(userDetails);
        log.info("Chat message in room {} from user id {}", normalizedRoomCode, userDetails.getId());

        ChatMessage outbound = ChatMessage.builder()
                .type(ChatMessage.MessageType.CHAT)
                .roomCode(normalizedRoomCode)
                .sender(displayName)
                .senderId(userDetails.getId())
                .content(message.getContent())
                .timestamp(LocalDateTime.now().toString())
                .build();
        messagingTemplate.convertAndSend("/topic/room/" + normalizedRoomCode + "/chat", outbound);
    }

    @MessageMapping("/room/{roomCode}/code")
    public void syncCode(@DestinationVariable String roomCode,
                         @Payload(required = false) CodeSyncMessage message,
                         Principal principal) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:code:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_CODE_MAX_REQUESTS,
                RateLimiterService.STOMP_CODE_WINDOW_MS,
                "Too many code sync updates sent. Please slow down."
        );

        if (message == null) {
            throw new BadRequestException("Code sync payload is required");
        }
        validatePayloadRoomMatch(normalizedRoomCode, message.getRoomCode());

        CodeSyncMessage.SyncType syncType = message.getType() != null
                ? message.getType()
                : CodeSyncMessage.SyncType.CODE_CHANGE;
        if (!ALLOWED_CODE_SYNC_TYPES.contains(syncType)) {
            throw new BadRequestException("Invalid code sync message type");
        }

        roomAuthorizationService.requireFileInRoomProject(normalizedRoomCode, message.getFileId());

        String content = message.getContent() != null ? message.getContent() : "";
        if (content.length() > MAX_CODE_CONTENT_LENGTH) {
            throw new BadRequestException("Code sync payload exceeds maximum allowed size");
        }
        validateOptionalCursorBounds(message.getLineNumber(), message.getColumn());

        CodeSyncMessage outbound = CodeSyncMessage.builder()
                .type(syncType)
                .roomCode(normalizedRoomCode)
                .fileId(message.getFileId())
                .sender(resolveDisplayName(userDetails))
                .senderId(userDetails.getId())
                .content(content)
                .lineNumber(message.getLineNumber())
                .column(message.getColumn())
                .userColor(sessionService.getUserColor(userDetails.getId()))
                .sequence(sessionService.nextFileSyncSequence(normalizedRoomCode, message.getFileId()))
                .build();
        messagingTemplate.convertAndSend("/topic/room/" + normalizedRoomCode + "/code", outbound);
    }

    @MessageMapping("/room/{roomCode}/cursor")
    public void broadcastCursor(@DestinationVariable String roomCode,
                                @Payload(required = false) CodeSyncMessage message,
                                Principal principal) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:cursor:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_CURSOR_MAX_REQUESTS,
                RateLimiterService.STOMP_CURSOR_WINDOW_MS,
                "Too many cursor updates sent. Please slow down."
        );

        if (message == null) {
            throw new BadRequestException("Cursor payload is required");
        }
        validatePayloadRoomMatch(normalizedRoomCode, message.getRoomCode());
        if (message.getType() != null && message.getType() != CodeSyncMessage.SyncType.CURSOR_MOVE) {
            throw new BadRequestException("Invalid cursor message type");
        }
        if (message.getFileId() != null) {
            roomAuthorizationService.requireFileInRoomProject(normalizedRoomCode, message.getFileId());
        }
        validateRequiredCursorBounds(message.getLineNumber(), message.getColumn());

        CodeSyncMessage outbound = CodeSyncMessage.builder()
                .type(CodeSyncMessage.SyncType.CURSOR_MOVE)
                .roomCode(normalizedRoomCode)
                .fileId(message.getFileId())
                .sender(resolveDisplayName(userDetails))
                .senderId(userDetails.getId())
                .content(null)
                .lineNumber(message.getLineNumber())
                .column(message.getColumn())
                .userColor(sessionService.getUserColor(userDetails.getId()))
                .build();
        messagingTemplate.convertAndSend("/topic/room/" + normalizedRoomCode + "/cursor", outbound);
    }

    @MessageMapping("/room/{roomCode}/join")
    public void joinRoom(@DestinationVariable String roomCode,
                         @Payload(required = false) UserPresence userPresence,
                         Principal principal,
                         @Header(name = SimpMessageHeaderAccessor.SESSION_ID_HEADER, required = false) String sessionId) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:presence:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_LIFECYCLE_MAX_REQUESTS,
                RateLimiterService.STOMP_LIFECYCLE_WINDOW_MS,
                "Too many room presence requests. Please slow down."
        );
        sessionService.registerUserPrincipal(userDetails.getId(), userDetails.getUsername());

        Long activeFileId = userPresence != null ? userPresence.getActiveFileId() : null;
        if (activeFileId != null) {
            roomAuthorizationService.requireFileInRoomProject(normalizedRoomCode, activeFileId);
        }
        sessionService.joinRoom(
                normalizedRoomCode,
                userDetails.getId(),
                resolveDisplayName(userDetails),
                activeFileId,
                sessionId
        );
    }

    @MessageMapping("/room/{roomCode}/leave")
    public void leaveRoom(@DestinationVariable String roomCode,
                          @Payload(required = false) UserPresence userPresence,
                          Principal principal,
                          @Header(name = SimpMessageHeaderAccessor.SESSION_ID_HEADER, required = false) String sessionId) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:presence:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_LIFECYCLE_MAX_REQUESTS,
                RateLimiterService.STOMP_LIFECYCLE_WINDOW_MS,
                "Too many room presence requests. Please slow down."
        );

        sessionService.leaveRoom(
                normalizedRoomCode,
                userDetails.getId(),
                resolveDisplayName(userDetails),
                sessionId
        );
    }

    // ==========================================
    // WebRTC Signaling & Call Management
    // ==========================================

    @MessageMapping("/room/{roomCode}/call/signal")
    public void handleCallSignal(@DestinationVariable String roomCode,
                                 @Payload(required = false) CallSignalingMessage message,
                                 Principal principal) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:call-signal:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_CALL_SIGNAL_MAX_REQUESTS,
                RateLimiterService.STOMP_CALL_SIGNAL_WINDOW_MS,
                "Too many call signals sent. Please slow down."
        );

        if (!sessionService.isUserInCall(normalizedRoomCode, userDetails.getId())) {
            throw new ForbiddenException("Forbidden: Active call participation required to send signals");
        }

        if (message == null || message.getType() == null) {
            throw new BadRequestException("Call signaling payload and type are required");
        }
        validatePayloadRoomMatch(normalizedRoomCode, message.getRoomCode());

        if (!ALLOWED_CLIENT_SIGNAL_TYPES.contains(message.getType())) {
            throw new ForbiddenException("Forbidden: Call signal type is not permitted");
        }

        Long targetId = message.getTargetId();
        Long receiverId = message.getReceiverId();
        if (targetId != null && receiverId != null && !targetId.equals(receiverId)) {
            throw new BadRequestException("Conflicting target participant identifiers");
        }
        Long effectiveTargetId = targetId != null ? targetId : receiverId;

        if (DIRECTED_SIGNAL_TYPES.contains(message.getType())) {
            if (effectiveTargetId == null) {
                throw new BadRequestException("Target participant ID is required for directed WebRTC signaling");
            }
            if (effectiveTargetId.equals(userDetails.getId())) {
                throw new BadRequestException("Target participant must be another participant");
            }
        }

        if (message.getSdp() != null && message.getSdp().length() > MAX_SDP_LENGTH) {
            throw new BadRequestException("Call signaling SDP exceeds maximum allowed size");
        }
        if (message.getCandidate() != null && String.valueOf(message.getCandidate()).length() > MAX_CANDIDATE_LENGTH) {
            throw new BadRequestException("Call signaling ICE candidate exceeds maximum allowed size");
        }
        if ((message.getType() == CallSignalingMessage.SignalType.OFFER
                || message.getType() == CallSignalingMessage.SignalType.ANSWER)
                && !StringUtils.hasText(message.getSdp())) {
            throw new BadRequestException("SDP payload is required for OFFER and ANSWER signals");
        }
        if (message.getType() == CallSignalingMessage.SignalType.ICE_CANDIDATE && message.getCandidate() == null) {
            throw new BadRequestException("Candidate payload is required for ICE_CANDIDATE signals");
        }

        if (effectiveTargetId != null) {
            if (!roomAuthorizationService.isActiveRoomMember(normalizedRoomCode, effectiveTargetId)
                    || !sessionService.isUserInCall(normalizedRoomCode, effectiveTargetId)) {
                throw new ForbiddenException("Forbidden: Target participant is not an active call participant in this room");
            }
        }

        if (message.getType() == CallSignalingMessage.SignalType.MEDIA_STATE_CHANGED) {
            sessionService.updateCallMediaState(
                    normalizedRoomCode,
                    userDetails.getId(),
                    message.getAudioEnabled(),
                    message.getVideoEnabled(),
                    message.getIsScreenSharing()
            );
        }

        CallSignalingMessage sanitized = CallSignalingMessage.builder()
                .type(message.getType())
                .roomCode(normalizedRoomCode)
                .senderId(userDetails.getId())
                .senderName(resolveDisplayName(userDetails))
                .targetId(effectiveTargetId)
                .receiverId(effectiveTargetId)
                .sdp(DIRECTED_SIGNAL_TYPES.contains(message.getType()) ? message.getSdp() : null)
                .candidate(DIRECTED_SIGNAL_TYPES.contains(message.getType()) ? message.getCandidate() : null)
                .audioEnabled(message.getAudioEnabled())
                .videoEnabled(message.getVideoEnabled())
                .isScreenSharing(message.getIsScreenSharing())
                .timestamp(LocalDateTime.now().toString())
                .build();

        if (DIRECTED_SIGNAL_TYPES.contains(message.getType())) {
            String targetPrincipalName = roomAuthorizationService.resolveTargetPrincipalName(effectiveTargetId, sessionService);
            messagingTemplate.convertAndSendToUser(
                    targetPrincipalName,
                    "/queue/room/" + normalizedRoomCode + "/call",
                    sanitized
            );
        } else {
            messagingTemplate.convertAndSend("/topic/room/" + normalizedRoomCode + "/call", sanitized);
        }
    }

    @MessageMapping("/room/{roomCode}/call/join")
    public void joinCall(@DestinationVariable String roomCode,
                         @Payload(required = false) CallParticipant participant,
                         Principal principal,
                         @Header(name = SimpMessageHeaderAccessor.SESSION_ID_HEADER, required = false) String sessionId) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:call-lifecycle:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_LIFECYCLE_MAX_REQUESTS,
                RateLimiterService.STOMP_LIFECYCLE_WINDOW_MS,
                "Too many call lifecycle requests. Please slow down."
        );
        sessionService.registerUserPrincipal(userDetails.getId(), userDetails.getUsername());

        boolean audioEnabled = participant == null || participant.isAudioEnabled();
        boolean videoEnabled = participant == null || participant.isVideoEnabled();
        boolean screenSharing = participant != null && participant.isScreenSharing();

        sessionService.joinCall(
                normalizedRoomCode,
                userDetails.getId(),
                resolveDisplayName(userDetails),
                audioEnabled,
                videoEnabled,
                screenSharing,
                sessionId
        );
    }

    @MessageMapping("/room/{roomCode}/call/leave")
    public void leaveCall(@DestinationVariable String roomCode,
                          @Payload(required = false) CallParticipant participant,
                          Principal principal,
                          @Header(name = SimpMessageHeaderAccessor.SESSION_ID_HEADER, required = false) String sessionId) {
        CustomUserDetails userDetails = roomAuthorizationService.requireAuthenticatedUser(principal);
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());
        checkRateLimit(
                "stomp:call-lifecycle:" + normalizedRoomCode + ":" + userDetails.getId(),
                RateLimiterService.STOMP_LIFECYCLE_MAX_REQUESTS,
                RateLimiterService.STOMP_LIFECYCLE_WINDOW_MS,
                "Too many call lifecycle requests. Please slow down."
        );

        sessionService.leaveCall(
                normalizedRoomCode,
                userDetails.getId(),
                resolveDisplayName(userDetails),
                sessionId
        );
    }

    @GetMapping("/api/rooms/{roomCode}/call/participants")
    @ResponseBody
    public ResponseEntity<List<CallParticipant>> getCallParticipants(
            @PathVariable String roomCode,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null || userDetails.getId() == null) {
            throw new UnauthorizedException("Authentication required to view call participants");
        }
        String normalizedRoomCode = roomAuthorizationService.requireNormalizedRoomCode(roomCode);
        roomAuthorizationService.requireActiveRoomMember(normalizedRoomCode, userDetails.getId());

        return ResponseEntity.ok(sessionService.getCallParticipants(normalizedRoomCode));
    }

    private void checkRateLimit(String key, int maxRequests, long windowMs, String errorMessage) {
        if (rateLimiterService != null) {
            rateLimiterService.checkOrThrow(key, maxRequests, windowMs, errorMessage);
        }
    }

    private void validateRequiredCursorBounds(Integer lineNumber, Integer column) {
        if (lineNumber == null || column == null) {
            throw new BadRequestException("Cursor lineNumber and column are required");
        }
        validateCursorValues(lineNumber, column);
    }

    private void validateOptionalCursorBounds(Integer lineNumber, Integer column) {
        if (lineNumber != null && (lineNumber < 1 || lineNumber > MAX_LINE_NUMBER)) {
            throw new BadRequestException("Cursor lineNumber out of valid range");
        }
        if (column != null && (column < 1 || column > MAX_COLUMN)) {
            throw new BadRequestException("Cursor column out of valid range");
        }
    }

    private void validateCursorValues(int lineNumber, int column) {
        if (lineNumber < 1 || lineNumber > MAX_LINE_NUMBER || column < 1 || column > MAX_COLUMN) {
            throw new BadRequestException("Cursor coordinates out of valid range");
        }
    }

    private void validatePayloadRoomMatch(String normalizedDestinationRoomCode, String payloadRoomCode) {
        if (StringUtils.hasText(payloadRoomCode)
                && !normalizedDestinationRoomCode.equals(payloadRoomCode.trim().toUpperCase(Locale.ROOT))) {
            throw new ForbiddenException("Forbidden: Cross-room message routing is not permitted");
        }
    }

    private String resolveDisplayName(CustomUserDetails userDetails) {
        if (StringUtils.hasText(userDetails.getFullName())) {
            return userDetails.getFullName();
        }
        return userDetails.getUsername();
    }
}
