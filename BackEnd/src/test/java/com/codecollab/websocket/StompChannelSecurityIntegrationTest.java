package com.codecollab.websocket;

import com.codecollab.entity.CollaborationRoom;
import com.codecollab.entity.CollaborationRoomMember;
import com.codecollab.entity.FileEntity;
import com.codecollab.entity.Project;
import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.mapper.FileMapper;
import com.codecollab.mapper.ProjectMapper;
import com.codecollab.mapper.RoomMapper;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.repository.CollaborationRoomRepository;
import com.codecollab.repository.FileRepository;
import com.codecollab.repository.ProjectRepository;
import com.codecollab.repository.UserRepository;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtTokenProvider;
import com.codecollab.security.RateLimiterService;
import com.codecollab.service.impl.CollaborationRoomServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.Lifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.SubscribableChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Spring WebSocket/STOMP broker and channel integration tests.
 * Uses real WebSocketConfig, SimpleBrokerMessageHandler, SimpAnnotationMethodMessageHandler,
 * StompAuthChannelInterceptor, StompOutboundAuthChannelInterceptor, and CollaborationSessionService.
 */
@SpringJUnitWebConfig(classes = {
        WebSocketConfig.class,
        StompAuthChannelInterceptor.class,
        StompOutboundAuthChannelInterceptor.class,
        StompDestinationPolicy.class,
        WebSocketRoomAuthorizationService.class,
        CollaborationSessionService.class,
        CollaborationWebSocketController.class,
        CollaborationRoomServiceImpl.class,
        RateLimiterService.class,
        StompChannelSecurityIntegrationTest.TestConfig.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class StompChannelSecurityIntegrationTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("codecollab-stomp-integ-test-key-32!".getBytes(StandardCharsets.UTF_8));

    @TestConfiguration
    @Import({})
    static class TestConfig {
        @Bean
        JwtTokenProvider jwtTokenProvider() {
            return new JwtTokenProvider(TEST_SECRET, 3600000L);
        }
    }

    @MockitoBean
    private CustomUserDetailsService customUserDetailsService;

    @MockitoBean
    private CollaborationRoomMemberRepository collaborationRoomMemberRepository;

    @MockitoBean
    private CollaborationRoomRepository collaborationRoomRepository;

    @MockitoBean
    private ProjectRepository projectRepository;

    @MockitoBean
    private FileRepository fileRepository;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private RoomMapper roomMapper;

    @MockitoBean
    private ProjectMapper projectMapper;

    @MockitoBean
    private FileMapper fileMapper;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    @Qualifier("clientInboundChannel")
    private MessageChannel clientInboundChannel;

    @Autowired
    @Qualifier("clientOutboundChannel")
    private SubscribableChannel clientOutboundChannel;

    @Autowired
    private CollaborationSessionService sessionService;

    @Autowired
    private CollaborationRoomServiceImpl collaborationRoomService;

    @Autowired
    private SimpMessagingTemplate simpMessagingTemplate;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private ApplicationContext applicationContext;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CustomUserDetails aliceDetails;
    private CustomUserDetails bobDetails;
    private CustomUserDetails outsiderDetails;

    @BeforeEach
    void setUp() {
        if (applicationContext instanceof Lifecycle lifecycle && !lifecycle.isRunning()) {
            lifecycle.start();
        }
        aliceDetails = new CustomUserDetails(User.builder()
                .id(1L)
                .fullName("Alice Developer")
                .email("alice@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build());
        bobDetails = new CustomUserDetails(User.builder()
                .id(2L)
                .fullName("Bob Collaborator")
                .email("bob@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build());
        outsiderDetails = new CustomUserDetails(User.builder()
                .id(99L)
                .fullName("Outsider User")
                .email("outsider@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build());

        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);
        when(customUserDetailsService.loadUserByUsername("bob@codecollab.io")).thenReturn(bobDetails);
        when(customUserDetailsService.loadUserByUsername("outsider@codecollab.io")).thenReturn(outsiderDetails);

        Project project = Project.builder().id(20L).name("Repo").owner(aliceDetails.getUser()).build();
        CollaborationRoom room = CollaborationRoom.builder()
                .id(50L)
                .roomCode("CC-123456")
                .project(project)
                .active(true)
                .build();
        FileEntity file5 = FileEntity.builder().id(5L).filePath("main.py").project(project).build();
        when(collaborationRoomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));
        when(fileRepository.existsByIdAndProjectId(5L, 20L)).thenReturn(true);
    }

    private String issueJwt(CustomUserDetails details) {
        Authentication auth = new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
        return jwtTokenProvider.generateToken(auth);
    }

    private Principal connectSession(CustomUserDetails user, String sessionId, List<Message<?>> outbound) throws InterruptedException {
        StompHeaderAccessor connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setSessionId(sessionId);
        connect.setSessionAttributes(new HashMap<>());
        connect.setNativeHeader("Authorization", "Bearer " + issueJwt(user));
        connect.setLeaveMutable(true);

        Message<?> msg = MessageBuilder.createMessage(new byte[0], connect.getMessageHeaders());
        assertTrue(clientInboundChannel.send(msg));
        Principal principal = MessageHeaderAccessor.getAccessor(msg, StompHeaderAccessor.class).getUser();
        assertNotNull(principal);

        long deadline = System.currentTimeMillis() + 3000L;
        while (System.currentTimeMillis() < deadline) {
            boolean acked = outbound.stream().anyMatch(m -> {
                SimpMessageHeaderAccessor acc = MessageHeaderAccessor.getAccessor(m, SimpMessageHeaderAccessor.class);
                return acc != null && SimpMessageType.CONNECT_ACK.equals(acc.getMessageType())
                        && sessionId.equals(acc.getSessionId());
            });
            if (acked) {
                return principal;
            }
            Thread.sleep(15L);
        }
        fail("Timed out waiting for CONNECT_ACK for session " + sessionId);
        return principal;
    }

    private void subscribeSession(String sessionId, String subId, String destination, Principal principal) {
        StompHeaderAccessor sub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        sub.setSessionId(sessionId);
        sub.setSessionAttributes(new HashMap<>());
        sub.setSubscriptionId(subId);
        sub.setDestination(destination);
        sub.setUser(principal);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(new byte[0], sub.getMessageHeaders())));
    }

    private void unsubscribeSession(String sessionId, String subId, Principal principal) {
        StompHeaderAccessor unsub = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        unsub.setSessionId(sessionId);
        unsub.setSessionAttributes(new HashMap<>());
        unsub.setSubscriptionId(subId);
        unsub.setUser(principal);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(new byte[0], unsub.getMessageHeaders())));
    }

    private void sendChat(String sessionId, String destination, Principal principal, ChatMessage payload) throws Exception {
        StompHeaderAccessor send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setSessionId(sessionId);
        send.setSessionAttributes(new HashMap<>());
        send.setDestination(destination);
        send.setUser(principal);
        byte[] bytes = objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(bytes, send.getMessageHeaders())));
    }

    private void awaitCondition(java.util.function.BooleanSupplier condition, String description) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 4000L;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(15L);
        }
        fail("Timed out waiting for: " + description);
    }

    private boolean hasOutboundChat(List<Message<?>> outbound, String sessionId, String subId, String expectedContent) {
        return outbound.stream().anyMatch(msg -> {
            SimpMessageHeaderAccessor acc = MessageHeaderAccessor.getAccessor(msg, SimpMessageHeaderAccessor.class);
            if (acc == null || !SimpMessageType.MESSAGE.equals(acc.getMessageType())) {
                return false;
            }
            if (!sessionId.equals(acc.getSessionId())) {
                return false;
            }
            if (subId != null && !subId.equals(acc.getSubscriptionId())) {
                return false;
            }
            String body = new String((byte[]) msg.getPayload(), StandardCharsets.UTF_8);
            return body.contains("\"content\":\"" + expectedContent + "\"");
        });
    }

    @Test
    @DisplayName("Full STOMP inbound channel flow enforces JWT, membership, anti-spoofing, and SessionDisconnectEvent cleanup")
    void testEndToEndStompChannelSecurityAndDisconnectCleanup() throws Exception {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 99L)).thenReturn(false);

        List<Message<?>> outboundMessages = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outboundMessages::add);

        Principal alicePrincipal = connectSession(aliceDetails, "sess-alice-1", outboundMessages);
        Principal outsiderPrincipal = connectSession(outsiderDetails, "sess-outsider-1", outboundMessages);

        // Outsider is rejected from subscribing or sending to CC-123456
        assertThrows(MessageDeliveryException.class, () ->
                subscribeSession("sess-outsider-1", "sub-outsider", "/topic/room/CC-123456/chat", outsiderPrincipal));

        assertThrows(MessageDeliveryException.class, () ->
                sendChat("sess-outsider-1", "/app/room/CC-123456/chat", outsiderPrincipal,
                        ChatMessage.builder().content("Intrusion").sender("Spoof").senderId(1L).build()));

        // Alice cannot publish directly to /topic/** broker destination
        assertThrows(MessageDeliveryException.class, () ->
                sendChat("sess-alice-1", "/topic/room/CC-123456/chat", alicePrincipal,
                        ChatMessage.builder().content("Direct broker bypass").build()));

        // Alice subscribes to chat, sends join, sends chat with spoofed senderId -> outbound carries Principal's identity
        subscribeSession("sess-alice-1", "sub-1", "/topic/room/CC-123456/chat", alicePrincipal);
        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 1,
                "Alice subscription registration");

        StompHeaderAccessor aliceJoin = StompHeaderAccessor.create(StompCommand.SEND);
        aliceJoin.setSessionId("sess-alice-1");
        aliceJoin.setSessionAttributes(new HashMap<>());
        aliceJoin.setDestination("/app/room/CC-123456/join");
        aliceJoin.setUser(alicePrincipal);
        byte[] joinBytes = objectMapper.writeValueAsString(
                UserPresence.builder().userId(999L).username("FakeName").build()
        ).getBytes(StandardCharsets.UTF_8);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(joinBytes, aliceJoin.getMessageHeaders())));

        sendChat("sess-alice-1", "/app/room/CC-123456/chat", alicePrincipal,
                ChatMessage.builder().type(ChatMessage.MessageType.JOIN).senderId(999L).sender("FakeName").content("Hello team").build());

        awaitCondition(() -> sessionService.getActiveUsers("CC-123456").size() == 1
                        && outboundMessages.stream()
                        .map(msg -> new String((byte[]) msg.getPayload(), StandardCharsets.UTF_8))
                        .anyMatch(body -> body.contains("\"content\":\"Hello team\"")
                                && body.contains("\"senderId\":1")
                                && body.contains("\"sender\":\"Alice Developer\"")
                                && body.contains("\"type\":\"CHAT\"")),
                "sanitized presence and chat message");

        // SessionDisconnectEvent cleans up Alice's session presence and subscription tracking without errors
        SimpMessageHeaderAccessor disconnectHeaders = SimpMessageHeaderAccessor.create(SimpMessageType.DISCONNECT);
        disconnectHeaders.setSessionId("sess-alice-1");
        disconnectHeaders.setUser(alicePrincipal);
        eventPublisher.publishEvent(new SessionDisconnectEvent(
                this,
                MessageBuilder.createMessage(new byte[0], disconnectHeaders.getMessageHeaders()),
                "sess-alice-1",
                CloseStatus.NORMAL,
                alicePrincipal
        ));
        assertTrue(sessionService.getActiveUsers("CC-123456").isEmpty());
        assertEquals(0, sessionService.getActiveSubscriptionCountForRoom("CC-123456"));
    }

    @Test
    @DisplayName("HTTP leave revokes only leaving user's subscriptions in that room while preserving other users and other rooms")
    void testHttpLeaveRevokesBrokerDeliveryInRoomOnly() throws Exception {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-OTHER9", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-OTHER9", 2L)).thenReturn(true);

        List<Message<?>> outbound = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outbound::add);

        Principal alice = connectSession(aliceDetails, "s-alice", outbound);
        Principal bob = connectSession(bobDetails, "s-bob", outbound);

        subscribeSession("s-alice", "alice-room1", "/topic/room/CC-123456/chat", alice);
        subscribeSession("s-alice", "alice-room2", "/topic/room/CC-OTHER9/chat", alice);
        subscribeSession("s-bob", "bob-room1", "/topic/room/CC-123456/chat", bob);

        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 2
                && sessionService.getActiveSubscriptionCountForRoom("CC-OTHER9") == 1,
                "initial room subscriptions");

        // 1. Before revocation: Alice and Bob both receive room 1 broadcasts
        sendChat("s-bob", "/app/room/CC-123456/chat", bob, ChatMessage.builder().content("Before leave").build());
        awaitCondition(() -> hasOutboundChat(outbound, "s-alice", "alice-room1", "Before leave")
                && hasOutboundChat(outbound, "s-bob", "bob-room1", "Before leave"),
                "pre-leave broadcasts delivered to both members");

        // 2. Alice leaves room CC-123456 via CollaborationRoomServiceImpl.leaveRoom
        CollaborationRoom room1 = CollaborationRoom.builder()
                .id(10L)
                .roomCode("CC-123456")
                .project(Project.builder().id(1L).owner(aliceDetails.getUser()).build())
                .createdBy(aliceDetails.getUser())
                .active(true)
                .build();
        CollaborationRoomMember aliceMember = CollaborationRoomMember.builder()
                .id(100L)
                .room(room1)
                .user(aliceDetails.getUser())
                .active(true)
                .build();
        when(collaborationRoomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room1));
        when(collaborationRoomMemberRepository.findByRoomIdAndUserId(10L, 1L)).thenReturn(Optional.of(aliceMember));

        outbound.clear();
        collaborationRoomService.leaveRoom("CC-123456", 1L);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(false);

        assertFalse(sessionService.isSubscriptionAuthorized("s-alice", "alice-room1", "CC-123456"));
        assertTrue(sessionService.isSubscriptionAuthorized("s-alice", "alice-room2", "CC-OTHER9"));
        assertTrue(sessionService.isSubscriptionAuthorized("s-bob", "bob-room1", "CC-123456"));

        // 3. Subsequent broadcast in CC-123456 reaches Bob ONLY (never Alice)
        sendChat("s-bob", "/app/room/CC-123456/chat", bob, ChatMessage.builder().content("After leave secret").build());
        awaitCondition(() -> hasOutboundChat(outbound, "s-bob", "bob-room1", "After leave secret"),
                "Bob receives post-leave message");
        // Wait briefly to confirm nothing reaches Alice on clientOutboundChannelExecutor
        Thread.sleep(100L);
        assertFalse(hasOutboundChat(outbound, "s-alice", "alice-room1", "After leave secret"),
                "Revoked member Alice must NOT receive subsequent room broadcasts");

        // 4. Alice's subscription in CC-OTHER9 remains active and receives broadcasts
        sendChat("s-bob", "/app/room/CC-OTHER9/chat", bob, ChatMessage.builder().content("Other room message").build());
        awaitCondition(() -> hasOutboundChat(outbound, "s-alice", "alice-room2", "Other room message"),
                "Alice still receives broadcasts in other room");
    }

    @Test
    @DisplayName("Room closure revokes all tracked subscriptions and blocks subsequent broker delivery")
    void testRoomClosureRevokesAllSubscriptions() throws Exception {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(true);

        List<Message<?>> outbound = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outbound::add);

        Principal alice = connectSession(aliceDetails, "s-alice", outbound);
        Principal bob = connectSession(bobDetails, "s-bob", outbound);

        subscribeSession("s-alice", "sub-a", "/topic/room/CC-123456/chat", alice);
        subscribeSession("s-bob", "sub-b", "/topic/room/CC-123456/chat", bob);
        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 2,
                "both subscriptions active");

        CollaborationRoom room = CollaborationRoom.builder()
                .id(10L)
                .roomCode("CC-123456")
                .project(Project.builder().id(1L).owner(aliceDetails.getUser()).build())
                .createdBy(aliceDetails.getUser())
                .active(true)
                .build();
        when(collaborationRoomRepository.findByRoomCode("CC-123456")).thenReturn(Optional.of(room));

        outbound.clear();
        collaborationRoomService.closeRoom("CC-123456", 1L);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(false);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(false);

        assertEquals(0, sessionService.getActiveSubscriptionCountForRoom("CC-123456"));
        assertFalse(sessionService.isSubscriptionAuthorized("s-alice", "sub-a", "CC-123456"));
        assertFalse(sessionService.isSubscriptionAuthorized("s-bob", "sub-b", "CC-123456"));

        // Even if a server-side template sends directly to /topic/room/CC-123456/chat after room closure,
        // both SimpleBroker unsubscription and outbound interceptor prevent delivery to any closed-room subscriber.
        simpMessagingTemplate.convertAndSend("/topic/room/CC-123456/chat",
                ChatMessage.builder().content("After close").build());
        Thread.sleep(100L);
        assertFalse(hasOutboundChat(outbound, "s-alice", "sub-a", "After close"));
        assertFalse(hasOutboundChat(outbound, "s-bob", "sub-b", "After close"));
    }

    @Test
    @DisplayName("Client UNSUBSCRIBE removes only the targeted subscription ID and preserves other subscriptions")
    void testClientUnsubscribeRemovesOnlySpecifiedSubscription() throws Exception {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(true);

        List<Message<?>> outbound = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outbound::add);

        Principal alice = connectSession(aliceDetails, "s-alice", outbound);
        Principal bob = connectSession(bobDetails, "s-bob", outbound);

        subscribeSession("s-alice", "sub-chat", "/topic/room/CC-123456/chat", alice);
        subscribeSession("s-alice", "sub-code", "/topic/room/CC-123456/code", alice);
        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 2,
                "both Alice subscriptions active");

        unsubscribeSession("s-alice", "sub-chat", alice);
        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 1,
                "chat subscription removed");

        assertFalse(sessionService.isSubscriptionAuthorized("s-alice", "sub-chat", "CC-123456"));
        assertTrue(sessionService.isSubscriptionAuthorized("s-alice", "sub-code", "CC-123456"));

        outbound.clear();
        sendChat("s-bob", "/app/room/CC-123456/chat", bob, ChatMessage.builder().content("After unsub").build());

        StompHeaderAccessor codeSend = StompHeaderAccessor.create(StompCommand.SEND);
        codeSend.setSessionId("s-bob");
        codeSend.setSessionAttributes(new HashMap<>());
        codeSend.setDestination("/app/room/CC-123456/code");
        codeSend.setUser(bob);
        byte[] codeBytes = objectMapper.writeValueAsString(
                CodeSyncMessage.builder().fileId(5L).content("print(1)").build()
        ).getBytes(StandardCharsets.UTF_8);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(codeBytes, codeSend.getMessageHeaders())));

        awaitCondition(() -> outbound.stream().anyMatch(msg -> {
            SimpMessageHeaderAccessor acc = MessageHeaderAccessor.getAccessor(msg, SimpMessageHeaderAccessor.class);
            return acc != null && SimpMessageType.MESSAGE.equals(acc.getMessageType())
                    && "s-alice".equals(acc.getSessionId())
                    && "sub-code".equals(acc.getSubscriptionId());
        }), "code subscription still receives messages");

        Thread.sleep(100L);
        assertFalse(hasOutboundChat(outbound, "s-alice", "sub-chat", "After unsub"),
                "Unsubscribed chat channel must not receive messages");
    }

    @Test
    @DisplayName("Lowercase and uppercase room code destinations route identically on canonical topics")
    void testLowercaseAndUppercaseRoomCodesRouteConsistently() throws Exception {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(true);

        List<Message<?>> outbound = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outbound::add);

        Principal alice = connectSession(aliceDetails, "s-alice", outbound);
        Principal bob = connectSession(bobDetails, "s-bob", outbound);

        // Alice subscribes with lowercase room code; Bob subscribes with uppercase room code
        subscribeSession("s-alice", "sub-lower", "/topic/room/cc-123456/chat", alice);
        subscribeSession("s-bob", "sub-upper", "/topic/room/CC-123456/chat", bob);
        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 2,
                "both canonicalized subscriptions registered");

        // Bob sends to lowercase /app destination; Alice sends to uppercase /app destination
        sendChat("s-bob", "/app/room/cc-123456/chat", bob, ChatMessage.builder().content("From lower").build());
        sendChat("s-alice", "/app/room/CC-123456/chat", alice, ChatMessage.builder().content("From upper").build());

        awaitCondition(() -> hasOutboundChat(outbound, "s-alice", "sub-lower", "From lower")
                && hasOutboundChat(outbound, "s-bob", "sub-upper", "From lower")
                && hasOutboundChat(outbound, "s-alice", "sub-lower", "From upper")
                && hasOutboundChat(outbound, "s-bob", "sub-upper", "From upper"),
                "cross-case routing delivery to both subscribers");
    }

    @Test
    @DisplayName("Concurrent HTTP leave and SUBSCRIBE race never leaves a revoked subscription active")
    void testConcurrentLeaveAndSubscribeDoesNotRestoreRevokedAccess() throws Exception {
        AtomicBoolean activeMember = new AtomicBoolean(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenAnswer(inv -> activeMember.get());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 30; round++) {
                activeMember.set(true);
                String sessionId = "race-sess-" + round;
                String subId = "race-sub-" + round;
                CountDownLatch start = new CountDownLatch(1);
                CountDownLatch done = new CountDownLatch(2);

                pool.submit(() -> {
                    try {
                        start.await();
                        sessionService.authorizeAndRegisterSubscription(
                                "CC-123456", 1L, sessionId, subId, activeMember::get);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });

                pool.submit(() -> {
                    try {
                        start.await();
                        activeMember.set(false);
                        sessionService.handleMemberRevoked(new RoomMemberRevokedEvent("CC-123456", 1L));
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });

                start.countDown();
                assertTrue(done.await(5, TimeUnit.SECONDS));

                assertFalse(sessionService.isSubscriptionAuthorized(sessionId, subId, "CC-123456"),
                        "Revoked subscription must NEVER remain authorized after concurrent leave/subscribe in round " + round);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("AUD-11: Directed WebRTC OFFER/ANSWER/ICE signals deliver strictly to target user's /user/queue without leaking to other room members")
    void testPrivateUserQueueCallSignalingIsolation() throws Exception {
        CustomUserDetails charlieDetails = new CustomUserDetails(User.builder()
                .id(3L)
                .fullName("Charlie Observer")
                .email("charlie@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build());
        when(customUserDetailsService.loadUserByUsername("charlie@codecollab.io")).thenReturn(charlieDetails);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 2L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 3L)).thenReturn(true);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 99L)).thenReturn(false);

        List<Message<?>> outbound = new CopyOnWriteArrayList<>();
        clientOutboundChannel.subscribe(outbound::add);

        Principal alice = connectSession(aliceDetails, "s-alice", outbound);
        Principal bob = connectSession(bobDetails, "s-bob", outbound);
        Principal charlie = connectSession(charlieDetails, "s-charlie", outbound);
        Principal outsider = connectSession(outsiderDetails, "s-outsider", outbound);

        // Publish SessionConnectedEvent as StompSubProtocolHandler does on WebSocket upgrade so SimpUserRegistry indexes each session
        for (var entry : List.of(
                new Object[]{"s-alice", alice},
                new Object[]{"s-bob", bob},
                new Object[]{"s-charlie", charlie}
        )) {
            StompHeaderAccessor connectedAcc = StompHeaderAccessor.create(StompCommand.CONNECTED);
            connectedAcc.setSessionId((String) entry[0]);
            connectedAcc.setUser((Principal) entry[1]);
            eventPublisher.publishEvent(new SessionConnectedEvent(
                    this,
                    MessageBuilder.createMessage(new byte[0], connectedAcc.getMessageHeaders()),
                    (Principal) entry[1]
            ));
        }

        // Unauthorized outsider cannot subscribe to private /user/queue call destination
        assertThrows(MessageDeliveryException.class, () ->
                subscribeSession("s-outsider", "sub-out", "/user/queue/room/CC-123456/call", outsider));

        // Bob and Charlie subscribe to both room call topic and private /user/queue call channel
        subscribeSession("s-bob", "sub-bob-topic", "/topic/room/CC-123456/call", bob);
        subscribeSession("s-bob", "sub-bob-user", "/user/queue/room/CC-123456/call", bob);
        subscribeSession("s-charlie", "sub-charlie-topic", "/topic/room/CC-123456/call", charlie);
        subscribeSession("s-charlie", "sub-charlie-user", "/user/queue/room/CC-123456/call", charlie);

        awaitCondition(() -> sessionService.getActiveSubscriptionCountForRoom("CC-123456") == 4,
                "all 4 call subscriptions registered");

        // All three join call
        for (var entry : List.of(
                new Object[]{"s-alice", alice},
                new Object[]{"s-bob", bob},
                new Object[]{"s-charlie", charlie}
        )) {
            StompHeaderAccessor joinAcc = StompHeaderAccessor.create(StompCommand.SEND);
            joinAcc.setSessionId((String) entry[0]);
            joinAcc.setSessionAttributes(new HashMap<>());
            joinAcc.setDestination("/app/room/CC-123456/call/join");
            joinAcc.setUser((Principal) entry[1]);
            assertTrue(clientInboundChannel.send(MessageBuilder.createMessage("{}".getBytes(StandardCharsets.UTF_8), joinAcc.getMessageHeaders())));
        }
        awaitCondition(() -> sessionService.isUserInCall("CC-123456", 1L)
                && sessionService.isUserInCall("CC-123456", 2L)
                && sessionService.isUserInCall("CC-123456", 3L), "all three callers active");

        outbound.clear();

        // Alice sends directed OFFER strictly to Bob (userId=2)
        StompHeaderAccessor offerAcc = StompHeaderAccessor.create(StompCommand.SEND);
        offerAcc.setSessionId("s-alice");
        offerAcc.setSessionAttributes(new HashMap<>());
        offerAcc.setDestination("/app/room/CC-123456/call/signal");
        offerAcc.setUser(alice);
        byte[] offerBytes = objectMapper.writeValueAsString(
                CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.OFFER)
                        .targetId(2L)
                        .sdp("v=0\r\nsecret-bob-sdp")
                        .build()
        ).getBytes(StandardCharsets.UTF_8);
        assertTrue(clientInboundChannel.send(MessageBuilder.createMessage(offerBytes, offerAcc.getMessageHeaders())));

        awaitCondition(() -> outbound.stream().anyMatch(msg -> {
            SimpMessageHeaderAccessor acc = MessageHeaderAccessor.getAccessor(msg, SimpMessageHeaderAccessor.class);
            return acc != null && SimpMessageType.MESSAGE.equals(acc.getMessageType())
                    && "s-bob".equals(acc.getSessionId())
                    && "sub-bob-user".equals(acc.getSubscriptionId())
                    && new String((byte[]) msg.getPayload(), StandardCharsets.UTF_8).contains("secret-bob-sdp");
        }), "Bob receives directed OFFER on /user/queue");

        Thread.sleep(100L);

        boolean leakedToTopicOrCharlie = outbound.stream().anyMatch(msg -> {
            SimpMessageHeaderAccessor acc = MessageHeaderAccessor.getAccessor(msg, SimpMessageHeaderAccessor.class);
            if (acc == null || !SimpMessageType.MESSAGE.equals(acc.getMessageType())) {
                return false;
            }
            String payload = new String((byte[]) msg.getPayload(), StandardCharsets.UTF_8);
            if (!payload.contains("secret-bob-sdp")) {
                return false;
            }
            return !"s-bob".equals(acc.getSessionId()) || !"sub-bob-user".equals(acc.getSubscriptionId());
        });
        assertFalse(leakedToTopicOrCharlie, "Private SDP OFFER must NEVER leak to /topic or Charlie");
    }
}
