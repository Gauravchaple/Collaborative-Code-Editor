package com.codecollab.websocket;

import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.exception.BadRequestException;
import com.codecollab.exception.ForbiddenException;
import com.codecollab.exception.UnauthorizedException;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CollaborationWebSocketControllerTest {

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private CollaborationRoomMemberRepository roomMemberRepository;

    private StompDestinationPolicy destinationPolicy;
    private WebSocketRoomAuthorizationService roomAuthorizationService;
    private CollaborationSessionService sessionService;
    private CollaborationWebSocketController controller;

    private CustomUserDetails aliceDetails;
    private CustomUserDetails bobDetails;
    private Principal alicePrincipal;
    private Principal bobPrincipal;

    @BeforeEach
    void setUp() {
        destinationPolicy = new StompDestinationPolicy();
        roomAuthorizationService = new WebSocketRoomAuthorizationService(roomMemberRepository, destinationPolicy);
        sessionService = new CollaborationSessionService(messagingTemplate);
        controller = new CollaborationWebSocketController(messagingTemplate, sessionService, roomAuthorizationService);

        User alice = User.builder()
                .id(1L)
                .fullName("Alice Developer")
                .email("alice@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();
        User bob = User.builder()
                .id(2L)
                .fullName("Bob Collaborator")
                .email("bob@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();

        aliceDetails = new CustomUserDetails(alice);
        bobDetails = new CustomUserDetails(bob);
        alicePrincipal = new UsernamePasswordAuthenticationToken(aliceDetails, null, aliceDetails.getAuthorities());
        bobPrincipal = new UsernamePasswordAuthenticationToken(bobDetails, null, bobDetails.getAuthorities());
    }

    @Test
    @DisplayName("Chat handler rejects unauthenticated, non-member, null content, and cross-room payloads")
    void testChatAuthorizationAndValidation() {
        ChatMessage validPayload = ChatMessage.builder().content("Hello").build();
        assertThrows(UnauthorizedException.class,
                () -> controller.sendChatMessage("CC-123456", validPayload, null));

        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(false);
        assertThrows(ForbiddenException.class,
                () -> controller.sendChatMessage("CC-123456", validPayload, alicePrincipal));

        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        assertThrows(BadRequestException.class,
                () -> controller.sendChatMessage("CC-123456", null, alicePrincipal));
        assertThrows(BadRequestException.class,
                () -> controller.sendChatMessage("CC-123456", ChatMessage.builder().content("   ").build(), alicePrincipal));

        ChatMessage crossRoom = ChatMessage.builder().roomCode("CC-OTHER9").content("Hi").build();
        assertThrows(ForbiddenException.class,
                () -> controller.sendChatMessage("CC-123456", crossRoom, alicePrincipal));
    }

    @Test
    @DisplayName("Chat, code, and cursor handlers overwrite spoofed fields and route lowercase/uppercase to canonical topics")
    void testChatCodeCursorAntiSpoofing() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);

        ChatMessage spoofedChat = ChatMessage.builder()
                .type(ChatMessage.MessageType.LEAVE)
                .roomCode("cc-123456")
                .sender("Bob Collaborator")
                .senderId(2L)
                .content("Legit message")
                .build();
        controller.sendChatMessage("cc-123456", spoofedChat, alicePrincipal);

        ArgumentCaptor<ChatMessage> chatCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room/CC-123456/chat"), chatCaptor.capture());
        ChatMessage sanitizedChat = chatCaptor.getValue();
        assertEquals(ChatMessage.MessageType.CHAT, sanitizedChat.getType());
        assertEquals("CC-123456", sanitizedChat.getRoomCode());
        assertEquals(1L, sanitizedChat.getSenderId());
        assertEquals("Alice Developer", sanitizedChat.getSender());
        assertEquals("Legit message", sanitizedChat.getContent());

        CodeSyncMessage spoofedCode = CodeSyncMessage.builder()
                .type(CodeSyncMessage.SyncType.CODE_CHANGE)
                .fileId(10L)
                .sender("Spoofed")
                .senderId(999L)
                .content("")
                .build();
        controller.syncCode("cc-123456", spoofedCode, alicePrincipal);

        ArgumentCaptor<CodeSyncMessage> codeCaptor = ArgumentCaptor.forClass(CodeSyncMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room/CC-123456/code"), codeCaptor.capture());
        CodeSyncMessage sanitizedCode = codeCaptor.getValue();
        assertEquals("CC-123456", sanitizedCode.getRoomCode());
        assertEquals(1L, sanitizedCode.getSenderId());
        assertEquals("Alice Developer", sanitizedCode.getSender());
        assertEquals("", sanitizedCode.getContent());
        assertEquals(1L, sanitizedCode.getSequence());

        // Second sync on same file increments sequence monotonically; different file tracks independently
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);
        controller.syncCode("cc-123456", CodeSyncMessage.builder().fileId(10L).content("v2").build(), alicePrincipal);
        controller.syncCode("cc-123456", CodeSyncMessage.builder().fileId(11L).content("other").build(), bobPrincipal);

        ArgumentCaptor<CodeSyncMessage> multiCaptor = ArgumentCaptor.forClass(CodeSyncMessage.class);
        verify(messagingTemplate, times(3)).convertAndSend(eq("/topic/room/CC-123456/code"), multiCaptor.capture());
        assertEquals(2L, multiCaptor.getAllValues().get(1).getSequence());
        assertEquals(1L, multiCaptor.getAllValues().get(2).getSequence());

        CodeSyncMessage spoofedCursor = CodeSyncMessage.builder()
                .fileId(10L)
                .sender("Spoofed")
                .senderId(999L)
                .lineNumber(5)
                .column(12)
                .userColor("javascript:alert(1)")
                .build();
        controller.broadcastCursor("CC-123456", spoofedCursor, alicePrincipal);

        ArgumentCaptor<CodeSyncMessage> cursorCaptor = ArgumentCaptor.forClass(CodeSyncMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room/CC-123456/cursor"), cursorCaptor.capture());
        CodeSyncMessage sanitizedCursor = cursorCaptor.getValue();
        assertEquals(CodeSyncMessage.SyncType.CURSOR_MOVE, sanitizedCursor.getType());
        assertEquals("CC-123456", sanitizedCursor.getRoomCode());
        assertEquals(1L, sanitizedCursor.getSenderId());
        assertEquals("Alice Developer", sanitizedCursor.getSender());
        assertNotEquals("javascript:alert(1)", sanitizedCursor.getUserColor());
    }

    @Test
    @DisplayName("WebSocket join does not grant DB membership and ignores spoofed userId/username")
    void testJoinAntiSpoofingAndNoSilentDbGrant() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(false);
        assertThrows(ForbiddenException.class,
                () -> controller.joinRoom("CC-123456", UserPresence.builder().userId(1L).build(), bobPrincipal, "s-bob"));

        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        UserPresence spoofedJoin = UserPresence.builder()
                .userId(999L)
                .username("Impersonator")
                .activeFileId(42L)
                .build();

        controller.joinRoom("CC-123456", spoofedJoin, alicePrincipal, "s-alice");

        List<UserPresence> active = sessionService.getActiveUsers("CC-123456");
        assertEquals(1, active.size());
        assertEquals(1L, active.get(0).getUserId());
        assertEquals("Alice Developer", active.get(0).getUsername());
        assertEquals(42L, active.get(0).getActiveFileId());

        verify(roomMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("Leave and call-leave ignore spoofed target userId and only remove the Principal's own session")
    void testLeaveAntiSpoofingPreventsKickingOtherUsers() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);

        controller.joinRoom("CC-123456", null, alicePrincipal, "s-alice");
        controller.joinRoom("CC-123456", null, bobPrincipal, "s-bob");
        controller.joinCall("CC-123456", CallParticipant.builder().userId(999L).username("Fake").build(), alicePrincipal, "s-alice");
        controller.joinCall("CC-123456", null, bobPrincipal, "s-bob");

        assertEquals(1L, sessionService.getCallParticipants("CC-123456").stream().filter(p -> p.getUserId().equals(1L)).count());
        assertEquals(2, sessionService.getCallParticipants("CC-123456").size());

        // Alice tries to spoof Bob's userId on leave and call/leave
        controller.leaveCall("CC-123456", CallParticipant.builder().userId(2L).username("Bob Collaborator").build(), alicePrincipal, "s-alice");
        controller.leaveRoom("CC-123456", UserPresence.builder().userId(2L).username("Bob Collaborator").build(), alicePrincipal, "s-alice");

        // Bob MUST remain present in both room and call; Alice was removed
        List<UserPresence> remainingUsers = sessionService.getActiveUsers("CC-123456");
        assertEquals(1, remainingUsers.size());
        assertEquals(2L, remainingUsers.get(0).getUserId());

        List<CallParticipant> remainingCallers = sessionService.getCallParticipants("CC-123456");
        assertEquals(1, remainingCallers.size());
        assertEquals(2L, remainingCallers.get(0).getUserId());
    }

    @Test
    @DisplayName("WebRTC signaling enforces active call participation in same room and prevents sender/type spoofing")
    void testWebRtcSignalingAuthorizationAndAntiSpoofing() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 3L))
                .thenReturn(false);

        controller.joinCall("CC-123456", null, alicePrincipal, "s-alice");

        // 1. Server-only lifecycle signals are forbidden from client /call/signal
        CallSignalingMessage forgedCallEnded = CallSignalingMessage.builder()
                .type(CallSignalingMessage.SignalType.CALL_ENDED)
                .build();
        assertThrows(ForbiddenException.class,
                () -> controller.handleCallSignal("CC-123456", forgedCallEnded, alicePrincipal));

        // 2. Cross-room target (user 3 is not member of CC-123456) rejected
        CallSignalingMessage crossRoomOffer = CallSignalingMessage.builder()
                .type(CallSignalingMessage.SignalType.OFFER)
                .targetId(3L)
                .sdp("v=0")
                .build();
        assertThrows(ForbiddenException.class,
                () -> controller.handleCallSignal("CC-123456", crossRoomOffer, alicePrincipal));

        // 3. Member 2 has NOT joined the call in CC-123456 yet -> rejected
        CallSignalingMessage notInCallOffer = CallSignalingMessage.builder()
                .type(CallSignalingMessage.SignalType.OFFER)
                .receiverId(2L)
                .sdp("v=0")
                .build();
        assertThrows(ForbiddenException.class,
                () -> controller.handleCallSignal("CC-123456", notInCallOffer, alicePrincipal));

        // 4. Missing target on OFFER rejected; self-target rejected
        assertThrows(BadRequestException.class,
                () -> controller.handleCallSignal("CC-123456",
                        CallSignalingMessage.builder().type(CallSignalingMessage.SignalType.ICE_CANDIDATE).build(),
                        alicePrincipal));
        assertThrows(BadRequestException.class,
                () -> controller.handleCallSignal("CC-123456",
                        CallSignalingMessage.builder().type(CallSignalingMessage.SignalType.OFFER).targetId(1L).build(),
                        alicePrincipal));

        // 5. Bob joins call in CC-123456 -> Alice's OFFER with spoofed senderId is sanitized and delivered
        controller.joinCall("CC-123456", null, bobPrincipal, "s-bob");
        reset(messagingTemplate);

        CallSignalingMessage validOfferWithSpoofedSender = CallSignalingMessage.builder()
                .type(CallSignalingMessage.SignalType.OFFER)
                .roomCode("CC-123456")
                .senderId(999L)
                .senderName("SpoofedSender")
                .receiverId(2L)
                .sdp("v=0\r\no=- 123")
                .build();

        controller.handleCallSignal("CC-123456", validOfferWithSpoofedSender, alicePrincipal);

        ArgumentCaptor<CallSignalingMessage> captor = ArgumentCaptor.forClass(CallSignalingMessage.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("bob@codecollab.io"),
                eq("/queue/room/CC-123456/call"),
                captor.capture()
        );
        verify(messagingTemplate, never()).convertAndSend(eq("/topic/room/CC-123456/call"), any(Object.class));

        CallSignalingMessage outbound = captor.getValue();
        assertEquals(CallSignalingMessage.SignalType.OFFER, outbound.getType());
        assertEquals(1L, outbound.getSenderId());
        assertEquals("Alice Developer", outbound.getSenderName());
        assertEquals(2L, outbound.getTargetId());
        assertEquals(2L, outbound.getReceiverId());
    }

    @Test
    @DisplayName("Disconnect cleanup handles single session, multi-tab sessions, and preserves persistent membership")
    void testDisconnectAndMultiSessionLifecycle() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);

        // Alice connects in 2 tabs (tab1 in presence+call, tab2 in presence only); Bob in 1 tab
        controller.joinRoom("CC-123456", null, alicePrincipal, "alice-tab-1");
        controller.joinCall("CC-123456", null, alicePrincipal, "alice-tab-1");
        controller.joinRoom("CC-123456", null, alicePrincipal, "alice-tab-2");
        controller.joinRoom("CC-123456", null, bobPrincipal, "bob-tab-1");

        // Disconnect Alice tab 1: Alice leaves call immediately, but remains in room presence via tab 2!
        sessionService.handleSessionDisconnect(new SessionDisconnectEvent(
                this,
                org.springframework.messaging.support.MessageBuilder.withPayload(new byte[0]).build(),
                "alice-tab-1",
                CloseStatus.NORMAL,
                alicePrincipal
        ));

        assertTrue(sessionService.getCallParticipants("CC-123456").isEmpty(),
                "Alice call participation from disconnected tab-1 should be removed");
        assertEquals(2, sessionService.getActiveUsers("CC-123456").size(),
                "Alice should stay present while tab-2 is still connected");

        // Disconnect Alice tab 2: Alice leaves room presence; Bob stays present
        sessionService.handleSessionDisconnect(new SessionDisconnectEvent(
                this,
                org.springframework.messaging.support.MessageBuilder.withPayload(new byte[0]).build(),
                "alice-tab-2",
                CloseStatus.NORMAL,
                alicePrincipal
        ));

        List<UserPresence> afterTab2 = sessionService.getActiveUsers("CC-123456");
        assertEquals(1, afterTab2.size());
        assertEquals(2L, afterTab2.get(0).getUserId());

        // Persistent DB membership must NEVER be deleted or deactivated on WebSocket disconnect
        verify(roomMemberRepository, never()).save(any());
        verify(roomMemberRepository, never()).delete(any());
        verify(roomMemberRepository, never()).deactivateAllByRoomId(any());
    }

    @Test
    @DisplayName("RoomClosedEvent clears live presence and active call state for the closed room")
    void testRoomClosedEventCleanup() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);

        controller.joinRoom("CC-123456", null, alicePrincipal, "alice-tab-1");
        controller.joinCall("CC-123456", null, alicePrincipal, "alice-tab-1");
        assertFalse(sessionService.getActiveUsers("CC-123456").isEmpty());
        assertFalse(sessionService.getCallParticipants("CC-123456").isEmpty());

        sessionService.handleRoomClosed(new RoomClosedEvent("CC-123456"));

        assertTrue(sessionService.getActiveUsers("CC-123456").isEmpty());
        assertTrue(sessionService.getCallParticipants("CC-123456").isEmpty());
        assertFalse(sessionService.isUserInCall("CC-123456", 1L));
    }

    @Test
    @DisplayName("Disconnected session tombstone prevents late joinRoom/joinCall from recreating ghost users")
    void testDisconnectedSessionCannotReinsertGhostState() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);

        sessionService.handleSessionDisconnect(new SessionDisconnectEvent(
                this,
                org.springframework.messaging.support.MessageBuilder.withPayload(new byte[0]).build(),
                "ghost-session-1",
                CloseStatus.NORMAL,
                alicePrincipal
        ));

        controller.joinRoom("CC-123456", null, alicePrincipal, "ghost-session-1");
        controller.joinCall("CC-123456", null, alicePrincipal, "ghost-session-1");

        assertTrue(sessionService.getActiveUsers("CC-123456").isEmpty());
        assertTrue(sessionService.getCallParticipants("CC-123456").isEmpty());
    }

    @Test
    @DisplayName("HTTP member revocation clears stale live presence and call state even if STOMP leave was not sent")
    void testHttpMemberRevocationClearsLiveState() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);

        controller.joinRoom("CC-123456", null, alicePrincipal, "s-alice");
        controller.joinCall("CC-123456", null, alicePrincipal, "s-alice");
        controller.joinRoom("CC-123456", null, bobPrincipal, "s-bob");

        sessionService.handleMemberRevoked(new RoomMemberRevokedEvent("CC-123456", 1L));

        List<UserPresence> users = sessionService.getActiveUsers("CC-123456");
        assertEquals(1, users.size());
        assertEquals(2L, users.get(0).getUserId());
        assertFalse(sessionService.isUserInCall("CC-123456", 1L));
    }

    @Test
    @DisplayName("AUD-11: Enforces non-caller signal denial, payload size limits, cursor bounds, syncType allowlist, and project file ownership")
    void testStage75PayloadFileAndCallMembershipValidation() {
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 1L))
                .thenReturn(true);
        when(roomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue("CC-123456", 2L))
                .thenReturn(true);

        // 1. Non-caller room member cannot send /call/signal
        controller.joinCall("CC-123456", null, bobPrincipal, "s-bob");
        assertThrows(ForbiddenException.class, () -> controller.handleCallSignal(
                "CC-123456",
                CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.OFFER)
                        .targetId(2L)
                        .sdp("v=0")
                        .build(),
                alicePrincipal
        ));

        // 2. Active caller media toggle emits to room call topic without SDP/candidate
        controller.joinCall("CC-123456", null, alicePrincipal, "s-alice");
        reset(messagingTemplate);
        controller.handleCallSignal(
                "CC-123456",
                CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.MEDIA_STATE_CHANGED)
                        .audioEnabled(false)
                        .videoEnabled(true)
                        .sdp("injected-sdp-must-be-stripped")
                        .build(),
                alicePrincipal
        );
        ArgumentCaptor<CallSignalingMessage> mediaCaptor = ArgumentCaptor.forClass(CallSignalingMessage.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/room/CC-123456/call"), mediaCaptor.capture());
        assertNull(mediaCaptor.getValue().getSdp());

        // 3. Oversized chat, oversized code, CURSOR_MOVE on /code, invalid cursor coords
        assertThrows(BadRequestException.class, () -> controller.sendChatMessage(
                "CC-123456",
                ChatMessage.builder().content("a".repeat(4_001)).build(),
                alicePrincipal
        ));
        assertThrows(BadRequestException.class, () -> controller.syncCode(
                "CC-123456",
                CodeSyncMessage.builder().fileId(10L).type(CodeSyncMessage.SyncType.CURSOR_MOVE).content("x").build(),
                alicePrincipal
        ));
        assertThrows(BadRequestException.class, () -> controller.syncCode(
                "CC-123456",
                CodeSyncMessage.builder().fileId(10L).content("c".repeat(512_001)).build(),
                alicePrincipal
        ));
        assertThrows(BadRequestException.class, () -> controller.broadcastCursor(
                "CC-123456",
                CodeSyncMessage.builder().lineNumber(0).column(1).build(),
                alicePrincipal
        ));
        assertThrows(BadRequestException.class, () -> controller.broadcastCursor(
                "CC-123456",
                CodeSyncMessage.builder().lineNumber(1).column(100_001).build(),
                alicePrincipal
        ));

        // 4. File ownership validation rejects fileId belonging to another project
        com.codecollab.repository.CollaborationRoomRepository roomRepo = mock(com.codecollab.repository.CollaborationRoomRepository.class);
        com.codecollab.repository.FileRepository fileRepo = mock(com.codecollab.repository.FileRepository.class);
        com.codecollab.repository.UserRepository userRepo = mock(com.codecollab.repository.UserRepository.class);
        com.codecollab.entity.Project project = com.codecollab.entity.Project.builder().id(20L).name("Repo").build();
        com.codecollab.entity.CollaborationRoom room = com.codecollab.entity.CollaborationRoom.builder()
                .id(50L).roomCode("CC-123456").project(project).active(true).build();
        when(roomRepo.findByRoomCode("CC-123456")).thenReturn(java.util.Optional.of(room));
        when(fileRepo.existsByIdAndProjectId(999L, 20L)).thenReturn(false);

        WebSocketRoomAuthorizationService strictAuth = new WebSocketRoomAuthorizationService(
                roomMemberRepository, destinationPolicy, roomRepo, fileRepo, userRepo);
        CollaborationWebSocketController strictController = new CollaborationWebSocketController(
                messagingTemplate, sessionService, strictAuth);

        assertThrows(ForbiddenException.class, () -> strictController.syncCode(
                "CC-123456",
                CodeSyncMessage.builder().fileId(999L).content("hack").build(),
                alicePrincipal
        ));
    }
}
