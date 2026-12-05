package com.codecollab.websocket;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Strict STOMP destination allowlist and canonical room-code parser.
 * All CodeCollab client SEND and SUBSCRIBE destinations are room-scoped;
 * unknown destinations, wildcards, and direct broker writes (/topic/**, /queue/**) are rejected.
 */
@Component
public class StompDestinationPolicy {

    private static final Pattern ROOM_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
    private static final Pattern RESOLVED_USER_CALL_QUEUE_PATTERN = Pattern.compile("^call-user[A-Za-z0-9_.:-]{1,128}$");

    private static final Set<String> ALLOWED_SEND_ROOM_ACTIONS = Set.of(
            "chat", "code", "cursor", "join", "leave"
    );

    private static final Set<String> ALLOWED_SEND_CALL_ACTIONS = Set.of(
            "signal", "join", "leave"
    );

    private static final Set<String> ALLOWED_SUBSCRIBE_CHANNELS = Set.of(
            "chat", "code", "cursor", "presence", "call"
    );

    public record ParsedDestination(String roomCode, String canonicalDestination) {
    }

    /**
     * Validates a client SEND destination against the strict allowlist and returns the normalized room code.
     */
    public Optional<String> extractAuthorizedRoomCodeForSend(String destination) {
        return parseSendDestination(destination).map(ParsedDestination::roomCode);
    }

    /**
     * Validates a client SEND destination and returns both normalized room code and canonical uppercase destination.
     */
    public Optional<ParsedDestination> parseSendDestination(String destination) {
        String[] segments = splitValidatedPath(destination);
        if (segments == null) {
            return Optional.empty();
        }

        if (!"app".equals(segments[0]) || !"room".equals(segments[1])) {
            return Optional.empty();
        }

        String roomCode = normalizeIfValidRoomCode(segments[2]);
        if (roomCode == null) {
            return Optional.empty();
        }

        if (segments.length == 4 && ALLOWED_SEND_ROOM_ACTIONS.contains(segments[3])) {
            return Optional.of(new ParsedDestination(roomCode, "/app/room/" + roomCode + "/" + segments[3]));
        }

        if (segments.length == 5 && "call".equals(segments[3]) && ALLOWED_SEND_CALL_ACTIONS.contains(segments[4])) {
            return Optional.of(new ParsedDestination(roomCode, "/app/room/" + roomCode + "/call/" + segments[4]));
        }

        return Optional.empty();
    }

    /**
     * Validates a client SUBSCRIBE destination against the strict allowlist and returns the normalized room code.
     */
    public Optional<String> extractAuthorizedRoomCodeForSubscribe(String destination) {
        return parseSubscribeDestination(destination).map(ParsedDestination::roomCode);
    }

    /**
     * Validates a client SUBSCRIBE destination against the strict allowlist and returns normalized room code and canonical destination.
     */
    public Optional<ParsedDestination> parseSubscribeDestination(String destination) {
        String[] segments = splitValidatedPath(destination);
        if (segments == null) {
            return Optional.empty();
        }

        if (segments.length == 4 && "topic".equals(segments[0]) && "room".equals(segments[1])) {
            String roomCode = normalizeIfValidRoomCode(segments[2]);
            if (roomCode == null) {
                return Optional.empty();
            }
            if (ALLOWED_SUBSCRIBE_CHANNELS.contains(segments[3])) {
                return Optional.of(new ParsedDestination(roomCode, "/topic/room/" + roomCode + "/" + segments[3]));
            }
            return Optional.empty();
        }

        if (segments.length == 5
                && "user".equals(segments[0])
                && "queue".equals(segments[1])
                && "room".equals(segments[2])
                && "call".equals(segments[4])) {
            String roomCode = normalizeIfValidRoomCode(segments[3]);
            if (roomCode == null) {
                return Optional.empty();
            }
            return Optional.of(new ParsedDestination(roomCode, "/user/queue/room/" + roomCode + "/call"));
        }

        return Optional.empty();
    }

    /**
     * Validates internal broker SUBSCRIBE/outbound destinations after UserDestinationMessageHandler translation.
     */
    public Optional<ParsedDestination> parseBrokerSubscribeDestination(String destination) {
        Optional<ParsedDestination> direct = parseSubscribeDestination(destination);
        if (direct.isPresent()) {
            return direct;
        }

        String[] segments = splitValidatedPath(destination);
        if (segments == null || segments.length != 4) {
            return Optional.empty();
        }
        if (!"queue".equals(segments[0]) || !"room".equals(segments[1])) {
            return Optional.empty();
        }

        String roomCode = normalizeIfValidRoomCode(segments[2]);
        if (roomCode == null) {
            return Optional.empty();
        }

        if (RESOLVED_USER_CALL_QUEUE_PATTERN.matcher(segments[3]).matches()) {
            return Optional.of(new ParsedDestination(roomCode, "/queue/room/" + roomCode + "/" + segments[3]));
        }

        return Optional.empty();
    }

    public Optional<String> extractAuthorizedRoomCodeForBrokerDestination(String destination) {
        return parseBrokerSubscribeDestination(destination).map(ParsedDestination::roomCode);
    }

    /**
     * Validates and normalizes a standalone room code (e.g. from a @DestinationVariable or @PathVariable).
     */
    public String validateAndNormalizeRoomCode(String roomCode) {
        String normalized = normalizeIfValidRoomCode(roomCode);
        if (normalized == null) {
            throw new com.codecollab.exception.BadRequestException("Invalid collaboration room code");
        }
        return normalized;
    }

    public boolean isValidRoomCode(String roomCode) {
        return roomCode != null && ROOM_CODE_PATTERN.matcher(roomCode).matches();
    }

    private String normalizeIfValidRoomCode(String roomCode) {
        if (roomCode == null || !roomCode.equals(roomCode.trim())) {
            return null;
        }
        if (!ROOM_CODE_PATTERN.matcher(roomCode).matches()) {
            return null;
        }
        return roomCode.toUpperCase(Locale.ROOT);
    }

    private String[] splitValidatedPath(String destination) {
        if (destination == null || destination.isEmpty()) {
            return null;
        }
        if (!destination.startsWith("/") || destination.endsWith("/")) {
            return null;
        }
        for (int i = 0; i < destination.length(); i++) {
            char ch = destination.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)
                    || ch == '?' || ch == '#' || ch == '*' || ch == '\\' || ch == '%') {
                return null;
            }
        }

        String[] segments = destination.substring(1).split("/", -1);
        if (segments.length < 4 || segments.length > 5) {
            return null;
        }
        for (String segment : segments) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return null;
            }
        }
        return segments;
    }
}
