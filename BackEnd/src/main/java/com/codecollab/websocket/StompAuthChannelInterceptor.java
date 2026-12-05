package com.codecollab.websocket;

import com.codecollab.exception.UnauthorizedException;
import com.codecollab.security.CustomUserDetails;
import com.codecollab.security.CustomUserDetailsService;
import com.codecollab.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

@Component
@Slf4j
public class StompAuthChannelInterceptor implements ExecutorChannelInterceptor {

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    static final String STOMP_SESSION_EXPIRES_AT_ATTR = "codecollab.ws.sessionExpiresAt";
    static final long DEFAULT_MAX_WS_SESSION_LIFETIME_MS = 24 * 60 * 60 * 1000L;
    private static final int MAX_TRACKED_SESSION_EXPIRIES = 50_000;

    private final JwtTokenProvider tokenProvider;
    private final CustomUserDetailsService customUserDetailsService;
    private final StompDestinationPolicy destinationPolicy;
    private final WebSocketRoomAuthorizationService roomAuthorizationService;
    private final CollaborationSessionService sessionService;
    private final Map<String, Long> sessionExpiryBySessionId = new ConcurrentHashMap<>();
    private LongSupplier clockMs = System::currentTimeMillis;

    void setClockMs(LongSupplier clockMs) {
        this.clockMs = clockMs != null ? clockMs : System::currentTimeMillis;
    }

    @Autowired
    public StompAuthChannelInterceptor(
            JwtTokenProvider tokenProvider,
            CustomUserDetailsService customUserDetailsService,
            StompDestinationPolicy destinationPolicy,
            WebSocketRoomAuthorizationService roomAuthorizationService,
            @Lazy @Nullable CollaborationSessionService sessionService) {
        this.tokenProvider = tokenProvider;
        this.customUserDetailsService = customUserDetailsService;
        this.destinationPolicy = destinationPolicy;
        this.roomAuthorizationService = roomAuthorizationService;
        this.sessionService = sessionService;
    }

    public StompAuthChannelInterceptor(
            JwtTokenProvider tokenProvider,
            CustomUserDetailsService customUserDetailsService,
            StompDestinationPolicy destinationPolicy,
            WebSocketRoomAuthorizationService roomAuthorizationService) {
        this(tokenProvider, customUserDetailsService, destinationPolicy, roomAuthorizationService, null);
    }

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        if (SimpMessageType.HEARTBEAT.equals(accessor.getMessageType())) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (command == null) {
            log.warn("Rejected STOMP frame with missing command");
            throw new MessageDeliveryException(message, "Forbidden: Unsupported STOMP command");
        }

        if (StompCommand.CONNECT.equals(command) || StompCommand.STOMP.equals(command)) {
            if (accessor.getUser() != null) {
                log.warn("Rejected duplicate STOMP {} authentication frame", command);
                throw new MessageDeliveryException(message, "Unauthorized: Connection already authenticated");
            }

            UsernamePasswordAuthenticationToken authentication = authenticateConnect(accessor, message);
            if (sessionService != null && authentication.getPrincipal() instanceof CustomUserDetails connectedUser) {
                sessionService.registerUserPrincipal(connectedUser.getId(), connectedUser.getUsername());
            }
            if (!accessor.isMutable()) {
                accessor = StompHeaderAccessor.wrap(message);
                accessor.setLeaveMutable(true);
                accessor.setUser(authentication);
                return MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders());
            }
            accessor.setUser(authentication);
            return message;
        }

        if (StompCommand.DISCONNECT.equals(command)) {
            if (StringUtils.hasText(accessor.getSessionId())) {
                sessionExpiryBySessionId.remove(accessor.getSessionId());
            }
            return message;
        }

        if (StompCommand.UNSUBSCRIBE.equals(command)) {
            if (sessionService != null) {
                sessionService.unregisterSubscription(accessor.getSessionId(), accessor.getSubscriptionId());
            }
            return message;
        }

        if (StompCommand.SEND.equals(command) || StompCommand.SUBSCRIBE.equals(command)) {
            CustomUserDetails userDetails;
            try {
                userDetails = roomAuthorizationService.requireAuthenticatedUser(accessor.getUser());
            } catch (UnauthorizedException ex) {
                log.warn("Rejected unauthenticated STOMP {} frame", command);
                throw new MessageDeliveryException(message, "Unauthorized: Authentication required");
            }
            if (isSessionExpired(accessor)) {
                String sessionId = accessor.getSessionId();
                if (StringUtils.hasText(sessionId)) {
                    sessionExpiryBySessionId.remove(sessionId);
                }
                if (sessionService != null && StringUtils.hasText(sessionId)) {
                    sessionService.expireSession(sessionId, accessor.getUser());
                }
                log.warn("Rejected STOMP {} for expired WebSocket JWT session (user id {})", command, userDetails.getId());
                throw new MessageDeliveryException(message, "Unauthorized: WebSocket session token expired");
            }
            if (sessionService != null) {
                sessionService.registerUserPrincipal(userDetails.getId(), userDetails.getUsername());
            }

            String destination = accessor.getDestination();
            Optional<StompDestinationPolicy.ParsedDestination> parsed = StompCommand.SEND.equals(command)
                    ? destinationPolicy.parseSendDestination(destination)
                    : destinationPolicy.parseSubscribeDestination(destination);

            if (parsed.isEmpty()) {
                log.warn("Rejected STOMP {} to disallowed destination for user id {}", command, userDetails.getId());
                throw new MessageDeliveryException(message, "Forbidden: Destination is not permitted");
            }

            String roomCode = parsed.get().roomCode();
            if (!roomAuthorizationService.isActiveRoomMember(roomCode, userDetails.getId())) {
                log.warn("Rejected STOMP {} for user id {} without active membership in room {}",
                        command, userDetails.getId(), roomCode);
                throw new MessageDeliveryException(message, "Forbidden: Active room membership required");
            }

            String canonicalDestination = parsed.get().canonicalDestination();
            if (!canonicalDestination.equals(destination)) {
                return rewriteDestination(message, accessor, canonicalDestination);
            }
            return message;
        }

        log.warn("Rejected unsupported STOMP {} frame", command);
        throw new MessageDeliveryException(message, "Forbidden: Unsupported STOMP command");
    }

    @Override
    public Message<?> beforeHandle(@NonNull Message<?> message,
                                   @NonNull MessageChannel channel,
                                   @NonNull MessageHandler handler) {
        if (!(handler instanceof SimpleBrokerMessageHandler) || sessionService == null) {
            return message;
        }

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || !StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            return message;
        }

        CustomUserDetails userDetails;
        try {
            userDetails = roomAuthorizationService.requireAuthenticatedUser(accessor.getUser());
        } catch (UnauthorizedException ex) {
            return null;
        }

        Optional<StompDestinationPolicy.ParsedDestination> parsed =
                destinationPolicy.parseBrokerSubscribeDestination(accessor.getDestination());
        if (parsed.isEmpty()) {
            return null;
        }

        String roomCode = parsed.get().roomCode();
        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();

        boolean registered = sessionService.authorizeAndRegisterSubscription(
                roomCode,
                userDetails.getId(),
                sessionId,
                subscriptionId,
                () -> roomAuthorizationService.isActiveRoomMember(roomCode, userDetails.getId())
        );

        if (!registered) {
            log.warn("Blocked STOMP SUBSCRIBE before broker registration for user id {} in room {}",
                    userDetails.getId(), roomCode);
            return null;
        }
        return message;
    }

    @Override
    public void afterMessageHandled(@NonNull Message<?> message,
                                    @NonNull MessageChannel channel,
                                    @NonNull MessageHandler handler,
                                    @Nullable Exception ex) {
        if (ex != null || !(handler instanceof SimpleBrokerMessageHandler) || sessionService == null) {
            return;
        }

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || !StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            return;
        }

        Optional<StompDestinationPolicy.ParsedDestination> parsed =
                destinationPolicy.parseBrokerSubscribeDestination(accessor.getDestination());
        if (parsed.isPresent()) {
            sessionService.confirmSubscriptionAfterBrokerHandle(
                    parsed.get().roomCode(),
                    accessor.getSessionId(),
                    accessor.getSubscriptionId()
            );
        }
    }

    private Message<?> rewriteDestination(Message<?> message,
                                          StompHeaderAccessor accessor,
                                          String canonicalDestination) {
        if (!accessor.isMutable()) {
            StompHeaderAccessor wrapped = StompHeaderAccessor.wrap(message);
            wrapped.setLeaveMutable(true);
            wrapped.setDestination(canonicalDestination);
            return MessageBuilder.createMessage(message.getPayload(), wrapped.getMessageHeaders());
        }
        accessor.setDestination(canonicalDestination);
        return message;
    }

    private UsernamePasswordAuthenticationToken authenticateConnect(StompHeaderAccessor accessor, Message<?> message) {
        String authHeader = accessor.getFirstNativeHeader(AUTHORIZATION_HEADER);
        if (!StringUtils.hasText(authHeader)) {
            authHeader = accessor.getFirstNativeHeader(AUTHORIZATION_HEADER.toLowerCase());
        }

        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            log.warn("Rejected STOMP CONNECT: missing or invalid Authorization header");
            throw new MessageDeliveryException(message, "Unauthorized: Missing or invalid authentication token");
        }

        String jwt = authHeader.substring(BEARER_PREFIX.length()).trim();
        Optional<Claims> parsedClaims = tokenProvider.parseAndValidateClaims(jwt);
        if (parsedClaims.isEmpty()) {
            log.warn("Rejected STOMP CONNECT: invalid or expired JWT");
            throw new MessageDeliveryException(message, "Unauthorized: Invalid or expired authentication token");
        }

        try {
            Claims claims = parsedClaims.get();
            String username = claims.getSubject();
            if (!StringUtils.hasText(username)) {
                log.warn("Rejected STOMP CONNECT: token subject is empty");
                throw new MessageDeliveryException(message, "Unauthorized: Invalid authentication token");
            }

            UserDetails userDetails = customUserDetailsService.loadUserByUsername(username);
            if (userDetails == null || !userDetails.isEnabled() || !userDetails.isAccountNonLocked()
                    || !userDetails.isAccountNonExpired() || !userDetails.isCredentialsNonExpired()) {
                log.warn("Rejected STOMP CONNECT: user account is unavailable");
                throw new MessageDeliveryException(message, "Unauthorized: Authentication failed");
            }

            long now = clockMs.getAsLong();
            Date jwtExp = claims.getExpiration();
            long maxSessionDeadline = now + DEFAULT_MAX_WS_SESSION_LIFETIME_MS;
            long effectiveExpiresAt = jwtExp != null
                    ? Math.min(jwtExp.getTime(), maxSessionDeadline)
                    : maxSessionDeadline;

            Map<String, Object> sessionAttributes = accessor.getSessionAttributes();
            if (sessionAttributes != null) {
                sessionAttributes.put(STOMP_SESSION_EXPIRES_AT_ATTR, effectiveExpiresAt);
            }
            recordSessionExpiry(accessor.getSessionId(), effectiveExpiresAt, now);

            return new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
        } catch (MessageDeliveryException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Rejected STOMP CONNECT: failed to resolve authenticated user");
            throw new MessageDeliveryException(message, "Unauthorized: Authentication failed");
        }
    }

    private void recordSessionExpiry(String sessionId, long expiresAtMs, long nowMs) {
        if (!StringUtils.hasText(sessionId)) {
            return;
        }
        if (sessionExpiryBySessionId.size() >= MAX_TRACKED_SESSION_EXPIRIES) {
            Iterator<Map.Entry<String, Long>> it = sessionExpiryBySessionId.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Long> entry = it.next();
                if (nowMs >= entry.getValue()) {
                    it.remove();
                }
            }
            if (sessionExpiryBySessionId.size() >= MAX_TRACKED_SESSION_EXPIRIES) {
                Iterator<String> trim = sessionExpiryBySessionId.keySet().iterator();
                if (trim.hasNext()) {
                    trim.next();
                    trim.remove();
                }
            }
        }
        sessionExpiryBySessionId.put(sessionId, expiresAtMs);
    }

    private boolean isSessionExpired(StompHeaderAccessor accessor) {
        long now = clockMs.getAsLong();
        String sessionId = accessor.getSessionId();
        if (StringUtils.hasText(sessionId)) {
            Long trackedExpiry = sessionExpiryBySessionId.get(sessionId);
            if (trackedExpiry != null && now >= trackedExpiry) {
                return true;
            }
        }
        Map<String, Object> sessionAttributes = accessor.getSessionAttributes();
        if (sessionAttributes != null) {
            Object rawExpiry = sessionAttributes.get(STOMP_SESSION_EXPIRES_AT_ATTR);
            if (rawExpiry instanceof Number num && now >= num.longValue()) {
                return true;
            }
        }
        return false;
    }
}
