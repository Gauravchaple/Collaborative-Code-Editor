package com.codecollab.websocket;

import com.codecollab.entity.Role;
import com.codecollab.entity.User;
import com.codecollab.repository.CollaborationRoomMemberRepository;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StompAuthChannelInterceptorTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("codecollab-stomp-unit-test-key-32b!".getBytes(StandardCharsets.UTF_8));
    private static final String OTHER_SECRET = Base64.getEncoder()
            .encodeToString("codecollab-stomp-other-test-key-32!".getBytes(StandardCharsets.UTF_8));

    private JwtTokenProvider realTokenProvider;

    @Mock
    private CustomUserDetailsService customUserDetailsService;

    @Mock
    private CollaborationRoomMemberRepository collaborationRoomMemberRepository;

    private StompDestinationPolicy destinationPolicy;
    private WebSocketRoomAuthorizationService roomAuthorizationService;
    private CollaborationSessionService sessionService;
    private StompAuthChannelInterceptor interceptor;
    private StompOutboundAuthChannelInterceptor outboundInterceptor;
    private ExecutorSubscribableChannel inboundChannel;
    private CustomUserDetails aliceDetails;

    @BeforeEach
    void setUp() {
        realTokenProvider = new JwtTokenProvider(TEST_SECRET, 3600000L);
        destinationPolicy = new StompDestinationPolicy();
        roomAuthorizationService = new WebSocketRoomAuthorizationService(
                collaborationRoomMemberRepository, destinationPolicy);
        sessionService = new CollaborationSessionService(mock(SimpMessagingTemplate.class));
        interceptor = new StompAuthChannelInterceptor(
                realTokenProvider, customUserDetailsService, destinationPolicy, roomAuthorizationService, sessionService);
        outboundInterceptor = new StompOutboundAuthChannelInterceptor(destinationPolicy, sessionService);
        inboundChannel = new ExecutorSubscribableChannel();
        inboundChannel.addInterceptor(interceptor);

        User alice = User.builder()
                .id(1L)
                .fullName("Alice Developer")
                .email("alice@codecollab.io")
                .password("encoded")
                .role(Role.ROLE_USER)
                .build();
        aliceDetails = new CustomUserDetails(alice);
    }

    private String issueToken(JwtTokenProvider provider, CustomUserDetails details) {
        Authentication auth = new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
        return provider.generateToken(auth);
    }

    private Message<byte[]> createStompMessage(StompCommand command, String authHeader, Principal user) {
        return createStompMessage(command, authHeader, user, null);
    }

    private Message<byte[]> createStompMessage(StompCommand command, String authHeader, Principal user, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setLeaveMutable(true);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (authHeader != null) {
            accessor.setNativeHeader("Authorization", authHeader);
        }
        if (user != null) {
            accessor.setUser(user);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    @DisplayName("Valid JWT on STOMP CONNECT authenticates and attaches CustomUserDetails Principal")
    void testValidJwtConnectAttachesPrincipal() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);

        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + validToken, null);
        Message<?> result = interceptor.preSend(connectMsg, inboundChannel);

        assertNotNull(result);
        StompHeaderAccessor resultAccessor = MessageHeaderAccessor.getAccessor(result, StompHeaderAccessor.class);
        assertNotNull(resultAccessor);
        assertNotNull(resultAccessor.getUser());
        assertInstanceOf(UsernamePasswordAuthenticationToken.class, resultAccessor.getUser());

        Authentication attachedAuth = (Authentication) resultAccessor.getUser();
        assertInstanceOf(CustomUserDetails.class, attachedAuth.getPrincipal());
        CustomUserDetails principal = (CustomUserDetails) attachedAuth.getPrincipal();
        assertEquals(1L, principal.getId());
        assertEquals("alice@codecollab.io", principal.getUsername());
    }

    @Test
    @DisplayName("Valid JWT on immutable STOMP CONNECT message wraps headers and attaches Principal")
    void testValidJwtImmutableMessageAttachesPrincipal() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("authorization", "Bearer " + validToken);
        Message<byte[]> immutableMsg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        Message<?> result = interceptor.preSend(immutableMsg, inboundChannel);

        assertNotNull(result);
        StompHeaderAccessor resultAccessor = MessageHeaderAccessor.getAccessor(result, StompHeaderAccessor.class);
        assertNotNull(resultAccessor);
        assertNotNull(resultAccessor.getUser());
        assertInstanceOf(UsernamePasswordAuthenticationToken.class, resultAccessor.getUser());

        Authentication attachedAuth = (Authentication) resultAccessor.getUser();
        assertInstanceOf(CustomUserDetails.class, attachedAuth.getPrincipal());
        CustomUserDetails principal = (CustomUserDetails) attachedAuth.getPrincipal();
        assertEquals(1L, principal.getId());
        assertEquals("alice@codecollab.io", principal.getUsername());
    }

    @Test
    @DisplayName("Missing Authorization header on STOMP CONNECT is rejected")
    void testMissingAuthorizationHeaderRejected() {
        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, null, null);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(connectMsg, inboundChannel)
        );
        assertTrue(ex.getMessage().contains("Unauthorized"));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Missing token after Bearer prefix on STOMP CONNECT is rejected")
    void testMissingTokenAfterBearerRejected() {
        Message<byte[]> blankBearerMsg = createStompMessage(StompCommand.CONNECT, "Bearer   ", null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(blankBearerMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Incorrect Authorization format without Bearer prefix is rejected")
    void testIncorrectBearerFormatRejected() {
        String validToken = issueToken(realTokenProvider, aliceDetails);

        Message<byte[]> basicAuthMsg = createStompMessage(StompCommand.CONNECT, "Basic dXNlcjpwYXNz", null);
        Message<byte[]> rawTokenMsg = createStompMessage(StompCommand.CONNECT, validToken, null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(basicAuthMsg, inboundChannel));
        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(rawTokenMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Malformed JWT on STOMP CONNECT is rejected")
    void testMalformedJwtRejected() {
        Message<byte[]> malformedMsg = createStompMessage(StompCommand.CONNECT, "Bearer not.a.valid.jwt", null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(malformedMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Tampered JWT signed with wrong key on STOMP CONNECT is rejected")
    void testTamperedJwtRejected() {
        JwtTokenProvider wrongKeyProvider = new JwtTokenProvider(OTHER_SECRET, 3600000L);
        String forgedToken = issueToken(wrongKeyProvider, aliceDetails);

        Message<byte[]> tamperedMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + forgedToken, null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(tamperedMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Expired JWT on STOMP CONNECT is rejected")
    void testExpiredJwtRejected() {
        JwtTokenProvider expiredProvider = new JwtTokenProvider(TEST_SECRET, -60000L);
        String expiredToken = issueToken(expiredProvider, aliceDetails);

        Message<byte[]> expiredMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + expiredToken, null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(expiredMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Valid JWT for nonexistent user is rejected safely without leaking details")
    void testNonexistentUserTokenRejectedSafely() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io"))
                .thenThrow(new UsernameNotFoundException("User not found with email: alice@codecollab.io"));

        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + validToken, null);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(connectMsg, inboundChannel)
        );
        assertEquals("Unauthorized: Authentication failed", ex.getMessage());
        assertFalse(ex.getMessage().contains("alice@codecollab.io"));
    }

    @Test
    @DisplayName("Subsequent SEND and SUBSCRIBE frames retain authenticated Principal and reject unauthenticated frames")
    void testSubsequentFramesRetainPrincipalAndRejectUnauthenticated() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);

        // 1. Authenticate on CONNECT via inbound channel
        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + validToken, null);
        Message<?> connected = interceptor.preSend(connectMsg, inboundChannel);
        Principal sessionUser = MessageHeaderAccessor.getAccessor(connected, StompHeaderAccessor.class).getUser();
        assertNotNull(sessionUser);

        // 2. Subsequent SUBSCRIBE and SEND with session Principal and active room membership pass through
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);

        Message<byte[]> subscribeMsg = createStompMessage(
                StompCommand.SUBSCRIBE, null, sessionUser, "/topic/room/CC-123456/chat");
        Message<byte[]> sendMsg = createStompMessage(
                StompCommand.SEND, null, sessionUser, "/app/room/CC-123456/chat");

        Message<?> subscribed = interceptor.preSend(subscribeMsg, inboundChannel);
        Message<?> sent = interceptor.preSend(sendMsg, inboundChannel);

        assertSame(sessionUser, MessageHeaderAccessor.getAccessor(subscribed, StompHeaderAccessor.class).getUser());
        assertSame(sessionUser, MessageHeaderAccessor.getAccessor(sent, StompHeaderAccessor.class).getUser());

        // 3. Unauthenticated SEND and SUBSCRIBE (null Principal) are rejected
        Message<byte[]> unauthSubscribe = createStompMessage(
                StompCommand.SUBSCRIBE, null, null, "/topic/room/CC-123456/chat");
        Message<byte[]> unauthSend = createStompMessage(
                StompCommand.SEND, null, null, "/app/room/CC-123456/chat");

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(unauthSubscribe, inboundChannel));
        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(unauthSend, inboundChannel));
    }

    @Test
    @DisplayName("Valid JWT on STOMP alias frame authenticates and attaches CustomUserDetails Principal")
    void testValidJwtStompAliasAttachesPrincipal() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);

        Message<byte[]> stompMsg = createStompMessage(StompCommand.STOMP, "Bearer " + validToken, null);
        Message<?> result = interceptor.preSend(stompMsg, inboundChannel);

        assertNotNull(result);
        StompHeaderAccessor resultAccessor = MessageHeaderAccessor.getAccessor(result, StompHeaderAccessor.class);
        assertNotNull(resultAccessor);
        assertInstanceOf(UsernamePasswordAuthenticationToken.class, resultAccessor.getUser());

        Authentication attachedAuth = (Authentication) resultAccessor.getUser();
        assertInstanceOf(CustomUserDetails.class, attachedAuth.getPrincipal());
        CustomUserDetails principal = (CustomUserDetails) attachedAuth.getPrincipal();
        assertEquals(1L, principal.getId());
        assertEquals("alice@codecollab.io", principal.getUsername());
    }

    @Test
    @DisplayName("STOMP alias frame rejects missing or invalid JWT")
    void testStompAliasRejectsMissingOrInvalidJwt() {
        Message<byte[]> missingAuthMsg = createStompMessage(StompCommand.STOMP, null, null);
        Message<byte[]> invalidJwtMsg = createStompMessage(StompCommand.STOMP, "Bearer not.a.valid.jwt", null);

        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(missingAuthMsg, inboundChannel));
        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(invalidJwtMsg, inboundChannel));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Duplicate CONNECT frame with existing Principal is rejected")
    void testDuplicateConnectWithExistingPrincipalRejected() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        Principal existingPrincipal = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());

        Message<byte[]> duplicateConnectMsg = createStompMessage(
                StompCommand.CONNECT, "Bearer " + validToken, existingPrincipal);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(duplicateConnectMsg, inboundChannel)
        );
        assertTrue(ex.getMessage().contains("Unauthorized"));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Duplicate STOMP frame with existing Principal is rejected")
    void testDuplicateStompWithExistingPrincipalRejected() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        Principal existingPrincipal = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());

        Message<byte[]> duplicateStompMsg = createStompMessage(
                StompCommand.STOMP, "Bearer " + validToken, existingPrincipal);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(duplicateStompMsg, inboundChannel)
        );
        assertTrue(ex.getMessage().contains("Unauthorized"));
        verifyNoInteractions(customUserDetailsService);
    }

    @Test
    @DisplayName("Disabled user account is rejected on STOMP CONNECT")
    void testDisabledUserRejected() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        UserDetails disabledUser = mock(UserDetails.class);
        when(disabledUser.isEnabled()).thenReturn(false);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(disabledUser);

        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + validToken, null);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(connectMsg, inboundChannel)
        );
        assertTrue(ex.getMessage().contains("Unauthorized"));
    }

    @Test
    @DisplayName("Locked user account is rejected on STOMP CONNECT")
    void testLockedUserRejected() {
        String validToken = issueToken(realTokenProvider, aliceDetails);
        UserDetails lockedUser = mock(UserDetails.class);
        when(lockedUser.isEnabled()).thenReturn(true);
        when(lockedUser.isAccountNonLocked()).thenReturn(false);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(lockedUser);

        Message<byte[]> connectMsg = createStompMessage(StompCommand.CONNECT, "Bearer " + validToken, null);

        MessageDeliveryException ex = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(connectMsg, inboundChannel)
        );
        assertTrue(ex.getMessage().contains("Unauthorized"));
    }

    @Test
    @DisplayName("DISCONNECT frame passes through cleanly with or without Principal")
    void testDisconnectPassesThroughCleanly() {
        Principal authenticatedPrincipal = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());

        Message<byte[]> authDisconnect = createStompMessage(StompCommand.DISCONNECT, null, authenticatedPrincipal);
        Message<byte[]> unauthDisconnect = createStompMessage(StompCommand.DISCONNECT, null, null);

        assertSame(authDisconnect, interceptor.preSend(authDisconnect, inboundChannel));
        assertSame(unauthDisconnect, interceptor.preSend(unauthDisconnect, inboundChannel));
    }

    @Test
    @DisplayName("Active room member is permitted for all allowlisted SEND and SUBSCRIBE destinations")
    void testActiveMemberAllowedSendAndSubscribe() {
        Principal sessionUser = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);

        String[] allowedSend = {
                "/app/room/CC-123456/chat",
                "/app/room/CC-123456/code",
                "/app/room/CC-123456/cursor",
                "/app/room/CC-123456/join",
                "/app/room/CC-123456/leave",
                "/app/room/CC-123456/call/signal",
                "/app/room/CC-123456/call/join",
                "/app/room/CC-123456/call/leave"
        };
        for (String dest : allowedSend) {
            Message<byte[]> msg = createStompMessage(StompCommand.SEND, null, sessionUser, dest);
            assertNotNull(interceptor.preSend(msg, inboundChannel), "Should permit SEND to " + dest);
        }

        String[] allowedSubscribe = {
                "/topic/room/CC-123456/chat",
                "/topic/room/CC-123456/code",
                "/topic/room/CC-123456/cursor",
                "/topic/room/CC-123456/presence",
                "/topic/room/CC-123456/call"
        };
        for (String dest : allowedSubscribe) {
            Message<byte[]> msg = createStompMessage(StompCommand.SUBSCRIBE, null, sessionUser, dest);
            assertNotNull(interceptor.preSend(msg, inboundChannel), "Should permit SUBSCRIBE to " + dest);
        }
    }

    @Test
    @DisplayName("Non-member, inactive membership, and closed room are rejected on SEND and SUBSCRIBE")
    void testNonMemberInactiveOrClosedRoomRejected() {
        Principal sessionUser = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-CLOSED", 1L)).thenReturn(false);

        Message<byte[]> sendMsg = createStompMessage(
                StompCommand.SEND, null, sessionUser, "/app/room/CC-CLOSED/chat");
        Message<byte[]> subMsg = createStompMessage(
                StompCommand.SUBSCRIBE, null, sessionUser, "/topic/room/CC-CLOSED/chat");

        MessageDeliveryException sendEx = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(sendMsg, inboundChannel)
        );
        MessageDeliveryException subEx = assertThrows(
                MessageDeliveryException.class,
                () -> interceptor.preSend(subMsg, inboundChannel)
        );
        assertTrue(sendEx.getMessage().contains("Active room membership required"));
        assertTrue(subEx.getMessage().contains("Active room membership required"));
    }

    @Test
    @DisplayName("Direct SEND to broker destinations, wildcards, malformed, and unknown destinations are rejected")
    void testDisallowedDestinationsRejected() {
        Principal sessionUser = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());

        String[] disallowedSend = {
                null,
                "/topic/room/CC-123456/chat",
                "/topic/room/CC-123456/presence",
                "/queue/room/CC-123456/chat",
                "/user/queue/errors",
                "/app/room/CC-123456/unknown",
                "/app/room/../chat",
                "/app/admin"
        };
        for (String dest : disallowedSend) {
            Message<byte[]> msg = createStompMessage(StompCommand.SEND, null, sessionUser, dest);
            assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(msg, inboundChannel),
                    "Should reject SEND to " + dest);
        }

        String[] disallowedSubscribe = {
                null,
                "/topic/**",
                "/topic/room/*",
                "/topic/room/CC-123456/*",
                "/topic/room/CC-123456/unknown",
                "/topic/room/../chat",
                "/queue/room/CC-123456/chat",
                "/app/room/CC-123456/chat"
        };
        for (String dest : disallowedSubscribe) {
            Message<byte[]> msg = createStompMessage(StompCommand.SUBSCRIBE, null, sessionUser, dest);
            assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(msg, inboundChannel),
                    "Should reject SUBSCRIBE to " + dest);
        }

        verifyNoInteractions(collaborationRoomMemberRepository);
    }

    @Test
    @DisplayName("Heartbeat and UNSUBSCRIBE pass through while unsupported inbound STOMP commands are rejected")
    void testHeartbeatUnsubscribeAndUnsupportedCommands() {
        Principal sessionUser = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());

        StompHeaderAccessor heartbeatAccessor = StompHeaderAccessor.createForHeartbeat();
        Message<byte[]> heartbeatMsg = MessageBuilder.createMessage(new byte[0], heartbeatAccessor.getMessageHeaders());
        assertSame(heartbeatMsg, interceptor.preSend(heartbeatMsg, inboundChannel));

        Message<byte[]> unsubMsg = createStompMessage(StompCommand.UNSUBSCRIBE, null, sessionUser, null);
        assertSame(unsubMsg, interceptor.preSend(unsubMsg, inboundChannel));

        Message<byte[]> ackMsg = createStompMessage(StompCommand.ACK, null, sessionUser, null);
        assertThrows(MessageDeliveryException.class, () -> interceptor.preSend(ackMsg, inboundChannel));
    }

    @Test
    @DisplayName("Lowercase SEND and SUBSCRIBE destinations are normalized to canonical uppercase room code")
    void testLowercaseDestinationsNormalizedToCanonical() {
        Principal sessionUser = new UsernamePasswordAuthenticationToken(
                aliceDetails, null, aliceDetails.getAuthorities());
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);

        Message<byte[]> lowerSub = createStompMessage(
                StompCommand.SUBSCRIBE, null, sessionUser, "/topic/room/cc-123456/chat");
        Message<byte[]> lowerSend = createStompMessage(
                StompCommand.SEND, null, sessionUser, "/app/room/cc-123456/code");

        Message<?> rewrittenSub = interceptor.preSend(lowerSub, inboundChannel);
        Message<?> rewrittenSend = interceptor.preSend(lowerSend, inboundChannel);

        assertEquals("/topic/room/CC-123456/chat",
                MessageHeaderAccessor.getAccessor(rewrittenSub, StompHeaderAccessor.class).getDestination());
        assertEquals("/app/room/CC-123456/code",
                MessageHeaderAccessor.getAccessor(rewrittenSend, StompHeaderAccessor.class).getDestination());
    }

    @Test
    @DisplayName("Outbound interceptor drops revoked or unrecognized MESSAGE frames and allows authorized ones")
    void testOutboundInterceptorDropsRevokedMessages() {
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);

        assertTrue(sessionService.authorizeAndRegisterSubscription(
                "CC-123456", 1L, "sess-1", "sub-1",
                () -> roomAuthorizationService.isActiveRoomMember("CC-123456", 1L)));

        SimpMessageHeaderAccessor allowedAccessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        allowedAccessor.setSessionId("sess-1");
        allowedAccessor.setSubscriptionId("sub-1");
        allowedAccessor.setDestination("/topic/room/CC-123456/chat");
        Message<byte[]> allowedMsg = MessageBuilder.createMessage(new byte[0], allowedAccessor.getMessageHeaders());

        assertNotNull(outboundInterceptor.preSend(allowedMsg, inboundChannel));

        // Revoke membership -> outbound preSend and beforeHandle must both drop delivery
        sessionService.handleMemberRevoked(new RoomMemberRevokedEvent("CC-123456", 1L));
        assertNull(outboundInterceptor.preSend(allowedMsg, inboundChannel));
        assertNull(outboundInterceptor.beforeHandle(allowedMsg, inboundChannel, mock(org.springframework.messaging.MessageHandler.class)));

        // Unrecognized outbound topic is dropped
        SimpMessageHeaderAccessor badDestAccessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        badDestAccessor.setSessionId("sess-1");
        badDestAccessor.setSubscriptionId("sub-1");
        badDestAccessor.setDestination("/topic/room/CC-123456/unknown");
        Message<byte[]> badDestMsg = MessageBuilder.createMessage(new byte[0], badDestAccessor.getMessageHeaders());
        assertNull(outboundInterceptor.preSend(badDestMsg, inboundChannel));
    }

    @Test
    @DisplayName("WebSocketConfig registers both inbound and outbound security interceptors")
    @SuppressWarnings("unchecked")
    void testWebSocketConfigRegistersInterceptor() throws Exception {
        WebSocketConfig config = new WebSocketConfig(interceptor, outboundInterceptor);
        ChannelRegistration inboundReg = new ChannelRegistration();
        ChannelRegistration outboundReg = new ChannelRegistration();

        config.configureClientInboundChannel(inboundReg);
        config.configureClientOutboundChannel(outboundReg);

        Method getInterceptors = ChannelRegistration.class.getDeclaredMethod("getInterceptors");
        getInterceptors.setAccessible(true);
        List<ChannelInterceptor> registeredInbound = (List<ChannelInterceptor>) getInterceptors.invoke(inboundReg);
        List<ChannelInterceptor> registeredOutbound = (List<ChannelInterceptor>) getInterceptors.invoke(outboundReg);

        assertTrue(registeredInbound.contains(interceptor));
        assertTrue(registeredOutbound.contains(outboundInterceptor));
    }

    @Test
    @DisplayName("AUD-16: Long-lived WebSocket session rejects SEND/SUBSCRIBE and expires state once JWT expires")
    void testLongLivedWebSocketSessionRejectsExpiredToken() {
        long now = System.currentTimeMillis();
        java.util.concurrent.atomic.AtomicLong fakeNowMs = new java.util.concurrent.atomic.AtomicLong(now);
        interceptor.setClockMs(fakeNowMs::get);

        JwtTokenProvider shortLivedProvider = new JwtTokenProvider(TEST_SECRET, 5_000L);
        StompAuthChannelInterceptor timedInterceptor = new StompAuthChannelInterceptor(
                shortLivedProvider, customUserDetailsService, destinationPolicy, roomAuthorizationService, sessionService);
        timedInterceptor.setClockMs(fakeNowMs::get);

        String jwt = issueToken(shortLivedProvider, aliceDetails);
        when(customUserDetailsService.loadUserByUsername("alice@codecollab.io")).thenReturn(aliceDetails);
        when(collaborationRoomMemberRepository.existsByRoomRoomCodeAndUserIdAndActiveTrueAndRoomActiveTrue(
                "CC-123456", 1L)).thenReturn(true);

        // 1. Connect with valid short-lived JWT at t = now
        StompHeaderAccessor connectAcc = StompHeaderAccessor.create(StompCommand.CONNECT);
        connectAcc.setLeaveMutable(true);
        connectAcc.setSessionId("long-lived-sess");
        connectAcc.setSessionAttributes(new java.util.HashMap<>());
        connectAcc.setNativeHeader("Authorization", "Bearer " + jwt);
        Message<?> connectedMsg = timedInterceptor.preSend(
                MessageBuilder.createMessage(new byte[0], connectAcc.getMessageHeaders()), inboundChannel);
        assertNotNull(connectedMsg);
        Principal authenticated = MessageHeaderAccessor.getAccessor(connectedMsg, StompHeaderAccessor.class).getUser();
        assertNotNull(authenticated);

        assertTrue(sessionService.authorizeAndRegisterSubscription(
                "CC-123456", 1L, "long-lived-sess", "sub-chat", () -> true));

        // 2. Active session SEND succeeds before expiration
        StompHeaderAccessor sendBefore = StompHeaderAccessor.create(StompCommand.SEND);
        sendBefore.setLeaveMutable(true);
        sendBefore.setSessionId("long-lived-sess");
        sendBefore.setSessionAttributes(connectAcc.getSessionAttributes());
        sendBefore.setDestination("/app/room/CC-123456/chat");
        sendBefore.setUser(authenticated);
        assertNotNull(timedInterceptor.preSend(
                MessageBuilder.createMessage(new byte[0], sendBefore.getMessageHeaders()), inboundChannel));

        // 3. Advance clock beyond token exp -> subsequent SEND fails with MessageDeliveryException and revokes session
        fakeNowMs.set(now + 10_000L);
        StompHeaderAccessor sendAfter = StompHeaderAccessor.create(StompCommand.SEND);
        sendAfter.setLeaveMutable(true);
        sendAfter.setSessionId("long-lived-sess");
        sendAfter.setSessionAttributes(connectAcc.getSessionAttributes());
        sendAfter.setDestination("/app/room/CC-123456/chat");
        sendAfter.setUser(authenticated);

        MessageDeliveryException ex = assertThrows(MessageDeliveryException.class, () ->
                timedInterceptor.preSend(MessageBuilder.createMessage(new byte[0], sendAfter.getMessageHeaders()), inboundChannel));
        assertTrue(ex.getMessage().contains("expired"));
        assertFalse(sessionService.isSubscriptionAuthorized("long-lived-sess", "sub-chat", "CC-123456"));
    }
}
