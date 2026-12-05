package com.codecollab.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Defense-in-depth outbound STOMP channel interceptor.
 * Blocks delivery of broker MESSAGE frames on clientOutboundChannel (both in preSend and beforeHandle)
 * if the target subscription has been revoked, unsubscribed, or disconnected.
 * Uses in-memory authorization state to avoid DB queries on high-frequency broadcasts.
 */
@Component
@Slf4j
public class StompOutboundAuthChannelInterceptor implements ExecutorChannelInterceptor {

    private final StompDestinationPolicy destinationPolicy;
    private final CollaborationSessionService sessionService;

    public StompOutboundAuthChannelInterceptor(
            StompDestinationPolicy destinationPolicy,
            @Lazy CollaborationSessionService sessionService) {
        this.destinationPolicy = destinationPolicy;
        this.sessionService = sessionService;
    }

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        return authorizeOutboundMessage(message);
    }

    @Override
    public Message<?> beforeHandle(@NonNull Message<?> message,
                                   @NonNull MessageChannel channel,
                                   @NonNull MessageHandler handler) {
        return authorizeOutboundMessage(message);
    }

    private Message<?> authorizeOutboundMessage(Message<?> message) {
        SimpMessageHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, SimpMessageHeaderAccessor.class);
        if (accessor == null || !SimpMessageType.MESSAGE.equals(accessor.getMessageType())) {
            return message;
        }

        String destination = accessor.getDestination();
        Optional<String> roomCode = destinationPolicy.extractAuthorizedRoomCodeForBrokerDestination(destination);
        if (roomCode.isEmpty()) {
            log.warn("Dropped outbound STOMP MESSAGE to unrecognized destination");
            return null;
        }

        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();
        if (!sessionService.isSubscriptionAuthorized(sessionId, subscriptionId, roomCode.get())) {
            log.warn("Dropped outbound STOMP MESSAGE for revoked/unauthorized subscription {} in room {}",
                    subscriptionId, roomCode.get());
            return null;
        }

        return message;
    }
}
