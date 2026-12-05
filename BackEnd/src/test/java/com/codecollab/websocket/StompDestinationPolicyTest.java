package com.codecollab.websocket;

import com.codecollab.exception.BadRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class StompDestinationPolicyTest {

    private StompDestinationPolicy policy;

    @BeforeEach
    void setUp() {
        policy = new StompDestinationPolicy();
    }

    @Test
    @DisplayName("Permits all allowlisted client SEND destinations and normalizes room code")
    void testPermitsAllowlistedSendDestinations() {
        String[] allowed = {
                "/app/room/CC-123456/chat",
                "/app/room/CC-123456/code",
                "/app/room/CC-123456/cursor",
                "/app/room/CC-123456/join",
                "/app/room/CC-123456/leave",
                "/app/room/CC-123456/call/signal",
                "/app/room/CC-123456/call/join",
                "/app/room/CC-123456/call/leave",
                "/app/room/cc-123456/chat"
        };

        for (String dest : allowed) {
            Optional<String> extracted = policy.extractAuthorizedRoomCodeForSend(dest);
            assertEquals(Optional.of("CC-123456"), extracted, "Expected allowed SEND destination: " + dest);
        }

        StompDestinationPolicy.ParsedDestination parsedLower =
                policy.parseSendDestination("/app/room/cc-123456/chat").orElseThrow();
        assertEquals("CC-123456", parsedLower.roomCode());
        assertEquals("/app/room/CC-123456/chat", parsedLower.canonicalDestination());
    }

    @Test
    @DisplayName("Permits all allowlisted client SUBSCRIBE destinations and normalizes room code")
    void testPermitsAllowlistedSubscribeDestinations() {
        String[] allowed = {
                "/topic/room/CC-123456/chat",
                "/topic/room/CC-123456/code",
                "/topic/room/CC-123456/cursor",
                "/topic/room/CC-123456/presence",
                "/topic/room/CC-123456/call",
                "/topic/room/cc-123456/presence"
        };

        for (String dest : allowed) {
            Optional<String> extracted = policy.extractAuthorizedRoomCodeForSubscribe(dest);
            assertEquals(Optional.of("CC-123456"), extracted, "Expected allowed SUBSCRIBE destination: " + dest);
        }

        StompDestinationPolicy.ParsedDestination parsedLower =
                policy.parseSubscribeDestination("/topic/room/cc-123456/presence").orElseThrow();
        assertEquals("CC-123456", parsedLower.roomCode());
        assertEquals("/topic/room/CC-123456/presence", parsedLower.canonicalDestination());
    }

    @Test
    @DisplayName("Rejects direct client SEND to broker destinations (/topic/**, /queue/**, /user/**)")
    void testRejectsDirectBrokerSendDestinations() {
        String[] disallowed = {
                "/topic/room/CC-123456/chat",
                "/topic/room/CC-123456/presence",
                "/topic/room/CC-123456/call",
                "/queue/room/CC-123456/chat",
                "/queue/notifications",
                "/user/queue/errors",
                "/topic/*"
        };

        for (String dest : disallowed) {
            assertTrue(policy.extractAuthorizedRoomCodeForSend(dest).isEmpty(),
                    "Broker destination should be rejected for SEND: " + dest);
        }
    }

    @Test
    @DisplayName("Rejects unknown, wildcard, traversal, and malformed SEND and SUBSCRIBE destinations")
    void testRejectsMalformedAndUnknownDestinations() {
        String[] invalid = {
                null,
                "",
                "   ",
                "app/room/CC-123456/chat",
                "/app/room/CC-123456/chat/",
                "/app/room//chat",
                "/app/room/../chat",
                "/app/room/CC-123456/admin",
                "/app/room/CC-123456/chat/extra",
                "/app/room/CC-123456/call/kick",
                "/app/admin/broadcast",
                "/topic/room/CC-123456/*",
                "/topic/room/*/chat",
                "/topic/room/CC-123456/unknown",
                "/topic/room/CC-123456/chat?token=1",
                "/topic/room/CC-123456/chat#frag",
                "/topic/room/CC%2F123/chat",
                "/topic/room/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/chat",
                "/queue/room/CC-123456/chat"
        };

        for (String dest : invalid) {
            assertTrue(policy.extractAuthorizedRoomCodeForSend(dest).isEmpty(),
                    "Should reject invalid SEND destination: " + dest);
            assertTrue(policy.extractAuthorizedRoomCodeForSubscribe(dest).isEmpty(),
                    "Should reject invalid SUBSCRIBE destination: " + dest);
        }
    }

    @Test
    @DisplayName("Permits /user/queue/room/{code}/call for client subscribe while blocking direct /queue/** subscriptions")
    void testUserQueueCallDestinationRules() {
        StompDestinationPolicy.ParsedDestination parsed =
                policy.parseSubscribeDestination("/user/queue/room/cc-123456/call").orElseThrow();
        assertEquals("CC-123456", parsed.roomCode());
        assertEquals("/user/queue/room/CC-123456/call", parsed.canonicalDestination());

        // Clients still cannot subscribe directly to /queue/** or non-call user queues
        assertTrue(policy.parseSubscribeDestination("/queue/room/CC-123456/call").isEmpty());
        assertTrue(policy.parseSubscribeDestination("/queue/room/CC-123456/call-user-sess1").isEmpty());
        assertTrue(policy.parseSubscribeDestination("/user/queue/room/CC-123456/chat").isEmpty());

        // Internal broker resolution of /user/queue/room/{code}/call is permitted
        StompDestinationPolicy.ParsedDestination brokerParsed =
                policy.parseBrokerSubscribeDestination("/queue/room/cc-123456/call-user-sess1").orElseThrow();
        assertEquals("CC-123456", brokerParsed.roomCode());
        assertEquals("/queue/room/CC-123456/call-user-sess1", brokerParsed.canonicalDestination());
    }

    @Test
    @DisplayName("validateAndNormalizeRoomCode rejects malformed room codes")
    void testValidateAndNormalizeRoomCode() {
        assertEquals("CC-123456", policy.validateAndNormalizeRoomCode("cc-123456"));
        assertThrows(BadRequestException.class, () -> policy.validateAndNormalizeRoomCode(null));
        assertThrows(BadRequestException.class, () -> policy.validateAndNormalizeRoomCode(" "));
        assertThrows(BadRequestException.class, () -> policy.validateAndNormalizeRoomCode("../admin"));
        assertThrows(BadRequestException.class, () -> policy.validateAndNormalizeRoomCode("CC 123"));
        assertThrows(BadRequestException.class, () -> policy.validateAndNormalizeRoomCode("A".repeat(33)));
    }
}
