package com.codecollab.websocket;

import com.codecollab.security.CustomUserDetails;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Thread-safe manager for live WebSocket room presence, WebRTC call participants,
 * STOMP subscription tracking and revocation, multi-session tracking,
 * SessionDisconnectEvent cleanup, and transaction-committed revocation/room-close cleanup.
 *
 * <p>Synchronization &amp; Deadlock-Free Lock Ordering:
 * <ul>
 *   <li>Fixed striped {@code roomLockStripes} protect per-room state.</li>
 *   <li>Fixed striped {@code sessionLockStripes} protect per-session reverse indexes, identity, and disconnect tombstones.</li>
 *   <li>Strict lock hierarchy: callers may hold {@code roomLock(roomCode) -> sessionLock(sessionKey)}, or acquire
 *       {@code sessionLock(sessionKey)} alone, and must NEVER acquire {@code roomLock} while holding {@code sessionLock}.</li>
 * </ul>
 * Persistent DB room membership (CollaborationRoomMember) is never modified here.
 */
@Service
@Slf4j
public class CollaborationSessionService {

    private static final int LOCK_STRIPES = 64;
    static final long DISCONNECT_TOMBSTONE_TTL_MS = 5 * 60 * 1000L;
    static final int MAX_DISCONNECT_TOMBSTONES = 10_000;
    private static final int EVICTION_CHECK_INTERVAL = 64;
    private static final byte[] EMPTY_PAYLOAD = new byte[0];

    private static final String[] USER_COLORS = {
            "#4ade80", "#60a5fa", "#f472b6", "#fbbf24", "#a78bfa",
            "#38bdf8", "#f87171", "#fb923c", "#34d399", "#c084fc"
    };

    public record SubscriptionKey(String sessionId, String subscriptionId) {
    }

    public record TrackedSubscription(String sessionId, String subscriptionId, String roomCode, Long userId) {
    }

    private final SimpMessagingTemplate messagingTemplate;
    private MessageChannel brokerChannel;

    // Fixed-size striped locks avoid unbounded lock object retention and enforce global lock ordering
    private final Object[] roomLockStripes = new Object[LOCK_STRIPES];
    private final Object[] sessionLockStripes = new Object[LOCK_STRIPES];
    private final AtomicInteger disconnectOpCounter = new AtomicInteger(0);

    private final Map<String, Map<Long, UserPresence>> activeUsersInRooms = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, CallParticipant>> activeCallParticipantsInRooms = new ConcurrentHashMap<>();

    // Per-room, per-user active STOMP session sets (multi-tab / multi-device safe)
    private final Map<String, Map<Long, Set<String>>> roomPresenceSessions = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, Set<String>>> roomCallSessions = new ConcurrentHashMap<>();

    // Reverse indexes keyed by STOMP sessionId (always mutated under sessionLock(sessionKey))
    private final Map<String, Long> sessionToUserId = new ConcurrentHashMap<>();
    private final Map<String, String> sessionToDisplayName = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> sessionToPresenceRooms = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> sessionToCallRooms = new ConcurrentHashMap<>();

    // Disconnected session tombstones (mutated/checked under sessionLock(sessionId))
    private final Map<String, Long> disconnectedSessions = new ConcurrentHashMap<>();

    // Authorized active STOMP subscriptions keyed by (sessionId, subscriptionId) and indexed by (roomCode, userId)
    private final Map<SubscriptionKey, TrackedSubscription> activeSubscriptions = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, Set<SubscriptionKey>>> roomUserSubscriptions = new ConcurrentHashMap<>();
    private final Map<String, Set<SubscriptionKey>> sessionSubscriptions = new ConcurrentHashMap<>();

    // Monotonic per-room, per-file sequence counters for stale/out-of-order CODE_CHANGE protection
    private final Map<String, Map<Long, Long>> roomFileSyncSequences = new ConcurrentHashMap<>();

    // Bounded mapping from userId -> STOMP Principal.getName() (email) for directed /user/queue routing
    private final Map<Long, String> userPrincipalNames = new ConcurrentHashMap<>();
    private static final int MAX_USER_PRINCIPALS = 50_000;

    public CollaborationSessionService(@Lazy SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            roomLockStripes[i] = new Object();
            sessionLockStripes[i] = new Object();
        }
    }

    @Autowired(required = false)
    public void setBrokerChannel(@Lazy @Qualifier("brokerChannel") MessageChannel brokerChannel) {
        this.brokerChannel = brokerChannel;
    }

    public String getUserColor(Long userId) {
        int colorIdx = (int) (Math.abs(userId != null ? userId : 0L) % USER_COLORS.length);
        return USER_COLORS[colorIdx];
    }

    public void registerUserPrincipal(Long userId, String principalName) {
        if (userId == null || !StringUtils.hasText(principalName)) {
            return;
        }
        if (userPrincipalNames.size() >= MAX_USER_PRINCIPALS && !userPrincipalNames.containsKey(userId)) {
            Iterator<Long> it = userPrincipalNames.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        userPrincipalNames.put(userId, principalName);
    }

    public Optional<String> getUserPrincipalName(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(userPrincipalNames.get(userId));
    }

    public Long nextFileSyncSequence(String rawRoomCode, Long fileId) {
        if (!StringUtils.hasText(rawRoomCode) || fileId == null) {
            return null;
        }
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, Long> fileMap = roomFileSyncSequences.computeIfAbsent(roomCode, k -> new ConcurrentHashMap<>());
            long next = fileMap.getOrDefault(fileId, 0L) + 1L;
            fileMap.put(fileId, next);
            return next;
        }
    }

    /**
     * Authorizes and registers an authorized STOMP SUBSCRIBE immediately before SimpleBrokerMessageHandler processes it.
     * Running membership validation and disconnected-session checks under roomLock -> sessionLock closes SUBSCRIBE vs leave/disconnect races.
     */
    public boolean authorizeAndRegisterSubscription(String rawRoomCode,
                                                    Long userId,
                                                    String sessionId,
                                                    String subscriptionId,
                                                    BooleanSupplier activeMemberCheck) {
        if (!StringUtils.hasText(rawRoomCode) || userId == null
                || !StringUtils.hasText(sessionId) || !StringUtils.hasText(subscriptionId)) {
            return false;
        }
        String roomCode = normalizeRoomCode(rawRoomCode);

        synchronized (roomLock(roomCode)) {
            if (isSessionDisconnected(sessionId)) {
                return false;
            }
            if (!activeMemberCheck.getAsBoolean()) {
                return false;
            }

            synchronized (sessionLock(sessionId)) {
                if (isSessionDisconnectedLocked(sessionId)) {
                    return false;
                }
                SubscriptionKey key = new SubscriptionKey(sessionId, subscriptionId);
                TrackedSubscription tracked = new TrackedSubscription(sessionId, subscriptionId, roomCode, userId);
                TrackedSubscription previous = activeSubscriptions.put(key, tracked);
                if (previous != null && !previous.roomCode().equals(roomCode)) {
                    removeRoomUserSubscriptionIndex(previous.roomCode(), previous.userId(), key);
                }

                roomUserSubscriptions
                        .computeIfAbsent(roomCode, k -> new ConcurrentHashMap<>())
                        .computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet())
                        .add(key);
                sessionSubscriptions
                        .computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet())
                        .add(key);
                recordSessionIdentityLocked(sessionId, userId, null);
                return true;
            }
        }
    }

    /**
     * Runs right after SimpleBrokerMessageHandler finishes registering a SUBSCRIBE frame.
     * If revocation/disconnect raced between beforeHandle and broker registration, immediately unsubscribes it.
     */
    public void confirmSubscriptionAfterBrokerHandle(String rawRoomCode, String sessionId, String subscriptionId) {
        if (!StringUtils.hasText(rawRoomCode) || !StringUtils.hasText(sessionId) || !StringUtils.hasText(subscriptionId)) {
            return;
        }
        String roomCode = normalizeRoomCode(rawRoomCode);

        synchronized (roomLock(roomCode)) {
            if (!isSubscriptionAuthorized(sessionId, subscriptionId, roomCode)) {
                dispatchInternalUnsubscribe(sessionId, subscriptionId);
            }
        }
    }

    public void unregisterSubscription(String sessionId, String subscriptionId) {
        if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(subscriptionId)) {
            return;
        }
        SubscriptionKey key = new SubscriptionKey(sessionId, subscriptionId);
        TrackedSubscription existing = activeSubscriptions.get(key);
        if (existing == null) {
            return;
        }

        synchronized (roomLock(existing.roomCode())) {
            synchronized (sessionLock(sessionId)) {
                if (activeSubscriptions.remove(key, existing)) {
                    removeRoomUserSubscriptionIndex(existing.roomCode(), existing.userId(), key);
                    removeSessionSubscriptionLocked(sessionId, key);
                    cleanupSessionIdentityIfUnusedLocked(sessionId);
                }
            }
        }
    }

    public boolean isSubscriptionAuthorized(String sessionId, String subscriptionId, String rawRoomCode) {
        if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(subscriptionId) || !StringUtils.hasText(rawRoomCode)) {
            return false;
        }
        if (isSessionDisconnected(sessionId)) {
            return false;
        }
        TrackedSubscription sub = activeSubscriptions.get(new SubscriptionKey(sessionId, subscriptionId));
        return sub != null && normalizeRoomCode(rawRoomCode).equals(sub.roomCode());
    }

    public int getActiveSubscriptionCountForRoom(String rawRoomCode) {
        if (!StringUtils.hasText(rawRoomCode)) {
            return 0;
        }
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, Set<SubscriptionKey>> userMap = roomUserSubscriptions.get(roomCode);
            if (userMap == null) {
                return 0;
            }
            return userMap.values().stream().mapToInt(Set::size).sum();
        }
    }

    public void joinRoom(String rawRoomCode, Long userId, String displayName, Long activeFileId, String sessionId) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        String sessionKey = resolveSessionKey(sessionId, userId);

        synchronized (roomLock(roomCode)) {
            synchronized (sessionLock(sessionKey)) {
                if (StringUtils.hasText(sessionId) && isSessionDisconnectedLocked(sessionId)) {
                    return;
                }
                recordSessionIdentityLocked(sessionKey, userId, displayName);
                sessionToPresenceRooms.computeIfAbsent(sessionKey, k -> ConcurrentHashMap.newKeySet()).add(roomCode);

                roomPresenceSessions
                        .computeIfAbsent(roomCode, k -> new ConcurrentHashMap<>())
                        .computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet())
                        .add(sessionKey);
            }

            Map<Long, UserPresence> users = activeUsersInRooms.computeIfAbsent(roomCode, k -> new ConcurrentHashMap<>());
            UserPresence existing = users.get(userId);
            boolean newlyJoinedRoom = (existing == null);

            UserPresence presence = UserPresence.builder()
                    .userId(userId)
                    .username(displayName)
                    .color(getUserColor(userId))
                    .status("ONLINE")
                    .activeFileId(activeFileId != null ? activeFileId : (existing != null ? existing.getActiveFileId() : null))
                    .joinedAt(existing != null && existing.getJoinedAt() != null
                            ? existing.getJoinedAt()
                            : LocalDateTime.now().toString())
                    .build();

            users.put(userId, presence);
            log.info("User id {} joined live presence in room {} (session active)", userId, roomCode);

            broadcastPresenceLocked(roomCode);

            if (newlyJoinedRoom) {
                ChatMessage joinChat = ChatMessage.builder()
                        .type(ChatMessage.MessageType.JOIN)
                        .roomCode(roomCode)
                        .sender(displayName)
                        .senderId(userId)
                        .content(displayName + " joined the room")
                        .timestamp(LocalDateTime.now().toString())
                        .build();
                messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/chat", joinChat);
            }

            broadcastCallPresenceLocked(roomCode);
        }
    }

    public void leaveRoom(String rawRoomCode, Long userId, String displayName, String sessionId) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        String sessionKey = resolveSessionKey(sessionId, userId);

        synchronized (roomLock(roomCode)) {
            boolean userStillPresent;
            synchronized (sessionLock(sessionKey)) {
                removeSessionRoomMappingLocked(sessionToPresenceRooms, sessionKey, roomCode);
                userStillPresent = removeRoomSession(roomPresenceSessions, roomCode, userId, sessionKey);
                cleanupSessionIdentityIfUnusedLocked(sessionKey);
            }

            // Clean up call participation tied to this leaving session as well
            leaveCallLocked(roomCode, userId, displayName, sessionKey);

            if (userStillPresent) {
                log.info("Session closed for user id {} in room {}; user remains present via another session",
                        userId, roomCode);
                return;
            }

            removeAllPresenceForUserLocked(roomCode, userId, displayName, "left live presence");
        }
    }

    public void joinCall(String rawRoomCode,
                         Long userId,
                         String displayName,
                         boolean audioEnabled,
                         boolean videoEnabled,
                         boolean screenSharing,
                         String sessionId) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        String sessionKey = resolveSessionKey(sessionId, userId);

        synchronized (roomLock(roomCode)) {
            synchronized (sessionLock(sessionKey)) {
                if (StringUtils.hasText(sessionId) && isSessionDisconnectedLocked(sessionId)) {
                    return;
                }
                recordSessionIdentityLocked(sessionKey, userId, displayName);
                sessionToCallRooms.computeIfAbsent(sessionKey, k -> ConcurrentHashMap.newKeySet()).add(roomCode);

                roomCallSessions
                        .computeIfAbsent(roomCode, k -> new ConcurrentHashMap<>())
                        .computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet())
                        .add(sessionKey);
            }

            Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.computeIfAbsent(
                    roomCode, k -> new ConcurrentHashMap<>());
            boolean wasEmpty = callMap.isEmpty();
            boolean newlyJoinedCall = !callMap.containsKey(userId);

            CallParticipant sanitized = CallParticipant.builder()
                    .userId(userId)
                    .username(displayName)
                    .color(getUserColor(userId))
                    .audioEnabled(audioEnabled)
                    .videoEnabled(videoEnabled)
                    .isScreenSharing(screenSharing)
                    .joinedAt(LocalDateTime.now().toString())
                    .build();

            callMap.put(userId, sanitized);
            log.info("User id {} joined call in room {}", userId, roomCode);

            if (wasEmpty) {
                CallSignalingMessage started = CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.CALL_STARTED)
                        .roomCode(roomCode)
                        .senderId(userId)
                        .senderName(displayName)
                        .timestamp(LocalDateTime.now().toString())
                        .build();
                messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/call", started);
            }

            if (newlyJoinedCall) {
                CallSignalingMessage userJoined = CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.USER_JOINED)
                        .roomCode(roomCode)
                        .senderId(userId)
                        .senderName(displayName)
                        .audioEnabled(sanitized.isAudioEnabled())
                        .videoEnabled(sanitized.isVideoEnabled())
                        .isScreenSharing(sanitized.isScreenSharing())
                        .payload(sanitized)
                        .timestamp(LocalDateTime.now().toString())
                        .build();
                messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/call", userJoined);
            }

            broadcastCallPresenceLocked(roomCode);
        }
    }

    public void leaveCall(String rawRoomCode, Long userId, String displayName, String sessionId) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        String sessionKey = resolveSessionKey(sessionId, userId);

        synchronized (roomLock(roomCode)) {
            leaveCallLocked(roomCode, userId, displayName, sessionKey);
        }
    }

    public void updateCallMediaState(String rawRoomCode,
                                     Long userId,
                                     Boolean audioEnabled,
                                     Boolean videoEnabled,
                                     Boolean screenSharing) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.get(roomCode);
            if (callMap == null) {
                return;
            }
            CallParticipant participant = callMap.get(userId);
            if (participant != null) {
                if (audioEnabled != null) {
                    participant.setAudioEnabled(audioEnabled);
                }
                if (videoEnabled != null) {
                    participant.setVideoEnabled(videoEnabled);
                }
                if (screenSharing != null) {
                    participant.setScreenSharing(screenSharing);
                }
            }
        }
    }

    public boolean isUserInCall(String rawRoomCode, Long userId) {
        if (!StringUtils.hasText(rawRoomCode) || userId == null) {
            return false;
        }
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.get(roomCode);
            return callMap != null && callMap.containsKey(userId);
        }
    }

    public List<CallParticipant> getCallParticipants(String rawRoomCode) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.get(roomCode);
            if (callMap == null || callMap.isEmpty()) {
                return Collections.emptyList();
            }
            return new ArrayList<>(callMap.values());
        }
    }

    public List<UserPresence> getActiveUsers(String rawRoomCode) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, UserPresence> users = activeUsersInRooms.get(roomCode);
            if (users == null || users.isEmpty()) {
                return Collections.emptyList();
            }
            return new ArrayList<>(users.values());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleMemberRevoked(RoomMemberRevokedEvent event) {
        if (event == null || !StringUtils.hasText(event.roomCode()) || event.userId() == null) {
            return;
        }
        String roomCode = normalizeRoomCode(event.roomCode());
        Long userId = event.userId();

        synchronized (roomLock(roomCode)) {
            revokeUserSubscriptionsLocked(roomCode, userId);

            clearUserRoomSessions(roomCallSessions, sessionToCallRooms, roomCode, userId);
            removeUserCallParticipantLocked(roomCode, userId, null);

            clearUserRoomSessions(roomPresenceSessions, sessionToPresenceRooms, roomCode, userId);
            removeAllPresenceForUserLocked(roomCode, userId, null, "revoked room presence");

            log.info("Revoked live subscriptions and session state for user id {} in room {}", userId, roomCode);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleRoomClosed(RoomClosedEvent event) {
        if (event == null || !StringUtils.hasText(event.roomCode())) {
            return;
        }
        String roomCode = normalizeRoomCode(event.roomCode());

        synchronized (roomLock(roomCode)) {
            revokeAllRoomSubscriptionsLocked(roomCode);

            clearRoomSessionIndex(roomCallSessions.remove(roomCode), sessionToCallRooms, roomCode);
            activeCallParticipantsInRooms.remove(roomCode);

            clearRoomSessionIndex(roomPresenceSessions.remove(roomCode), sessionToPresenceRooms, roomCode);
            activeUsersInRooms.remove(roomCode);
            roomFileSyncSequences.remove(roomCode);

            log.info("Revoked all subscriptions and cleared live session state for closed room {}", roomCode);
        }
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        if (event == null || !StringUtils.hasText(event.getSessionId())) {
            return;
        }
        cleanupSession(event.getSessionId(), event.getUser());
    }

    public void expireSession(String sessionId, Principal principal) {
        cleanupSession(sessionId, principal);
    }

    private void cleanupSession(String sessionId, Principal fallbackPrincipal) {
        if (!StringUtils.hasText(sessionId)) {
            return;
        }

        // Phase 1 (sessionLock only): mark disconnected tombstone and atomically snapshot reverse indexes
        Set<SubscriptionKey> subsSnapshot;
        Set<String> callRoomsSnapshot;
        Set<String> presenceRoomsSnapshot;
        Long userId;
        String displayName;

        synchronized (sessionLock(sessionId)) {
            recordDisconnectedSessionLocked(sessionId, System.currentTimeMillis());

            Set<SubscriptionKey> subs = sessionSubscriptions.remove(sessionId);
            subsSnapshot = subs != null ? new HashSet<>(subs) : Collections.emptySet();

            Set<String> callRooms = sessionToCallRooms.remove(sessionId);
            callRoomsSnapshot = callRooms != null ? new HashSet<>(callRooms) : Collections.emptySet();

            Set<String> presenceRooms = sessionToPresenceRooms.remove(sessionId);
            presenceRoomsSnapshot = presenceRooms != null ? new HashSet<>(presenceRooms) : Collections.emptySet();

            userId = sessionToUserId.remove(sessionId);
            displayName = sessionToDisplayName.remove(sessionId);
        }

        // Phase 2 (roomLock -> sessionLock, never sessionLock -> roomLock): clean up per-room state idempotently
        for (SubscriptionKey key : subsSnapshot) {
            TrackedSubscription existing = activeSubscriptions.get(key);
            if (existing != null) {
                synchronized (roomLock(existing.roomCode())) {
                    if (activeSubscriptions.remove(key, existing)) {
                        removeRoomUserSubscriptionIndex(existing.roomCode(), existing.userId(), key);
                    }
                }
            }
        }

        if (userId == null) {
            if (fallbackPrincipal instanceof Authentication auth && auth.getPrincipal() instanceof CustomUserDetails details) {
                userId = details.getId();
                displayName = resolveDisplayName(details);
            }
        }

        if (userId == null) {
            return;
        }

        for (String roomCode : callRoomsSnapshot) {
            synchronized (roomLock(roomCode)) {
                leaveCallLocked(roomCode, userId, displayName, sessionId);
            }
        }

        for (String roomCode : presenceRoomsSnapshot) {
            synchronized (roomLock(roomCode)) {
                boolean userStillPresent;
                synchronized (sessionLock(sessionId)) {
                    userStillPresent = removeRoomSession(roomPresenceSessions, roomCode, userId, sessionId);
                }
                if (!userStillPresent) {
                    removeAllPresenceForUserLocked(roomCode, userId, displayName, "cleaned up presence on disconnect");
                }
            }
        }
    }

    private void revokeUserSubscriptionsLocked(String roomCode, Long userId) {
        Map<Long, Set<SubscriptionKey>> roomMap = roomUserSubscriptions.get(roomCode);
        if (roomMap == null) {
            return;
        }
        Set<SubscriptionKey> keys = roomMap.remove(userId);
        if (roomMap.isEmpty()) {
            roomUserSubscriptions.remove(roomCode);
        }
        if (keys == null) {
            return;
        }
        for (SubscriptionKey key : keys) {
            removeTrackedSubscriptionEntryLocked(key);
        }
    }

    private void revokeAllRoomSubscriptionsLocked(String roomCode) {
        Map<Long, Set<SubscriptionKey>> roomMap = roomUserSubscriptions.remove(roomCode);
        if (roomMap == null) {
            return;
        }
        for (Set<SubscriptionKey> keys : roomMap.values()) {
            for (SubscriptionKey key : keys) {
                removeTrackedSubscriptionEntryLocked(key);
            }
        }
    }

    private void removeTrackedSubscriptionEntryLocked(SubscriptionKey key) {
        synchronized (sessionLock(key.sessionId())) {
            activeSubscriptions.remove(key);
            removeSessionSubscriptionLocked(key.sessionId(), key);
            cleanupSessionIdentityIfUnusedLocked(key.sessionId());
        }
        dispatchInternalUnsubscribe(key.sessionId(), key.subscriptionId());
    }

    private void dispatchInternalUnsubscribe(String sessionId, String subscriptionId) {
        if (brokerChannel == null || !StringUtils.hasText(sessionId) || !StringUtils.hasText(subscriptionId)) {
            return;
        }
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        Message<byte[]> unsubMsg = MessageBuilder.createMessage(EMPTY_PAYLOAD, accessor.getMessageHeaders());
        brokerChannel.send(unsubMsg);
    }

    private void removeAllPresenceForUserLocked(String roomCode, Long userId, String displayName, String reason) {
        Map<Long, UserPresence> users = activeUsersInRooms.get(roomCode);
        if (users == null) {
            return;
        }
        UserPresence removed = users.remove(userId);
        if (users.isEmpty()) {
            activeUsersInRooms.remove(roomCode);
        }
        if (removed != null) {
            String resolvedName = StringUtils.hasText(displayName) ? displayName : removed.getUsername();
            log.info("User id {} {} in room {}", userId, reason, roomCode);
            broadcastPresenceLocked(roomCode);

            ChatMessage leaveChat = ChatMessage.builder()
                    .type(ChatMessage.MessageType.LEAVE)
                    .roomCode(roomCode)
                    .sender(resolvedName)
                    .senderId(userId)
                    .content(resolvedName + " left the room")
                    .timestamp(LocalDateTime.now().toString())
                    .build();
            messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/chat", leaveChat);
        }
    }

    private void leaveCallLocked(String roomCode, Long userId, String displayName, String sessionKey) {
        boolean userStillInCall;
        synchronized (sessionLock(sessionKey)) {
            removeSessionRoomMappingLocked(sessionToCallRooms, sessionKey, roomCode);
            userStillInCall = removeRoomSession(roomCallSessions, roomCode, userId, sessionKey);
            cleanupSessionIdentityIfUnusedLocked(sessionKey);
        }

        if (userStillInCall) {
            return;
        }

        removeUserCallParticipantLocked(roomCode, userId, displayName);
    }

    private void removeUserCallParticipantLocked(String roomCode, Long userId, String displayName) {
        Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.get(roomCode);
        if (callMap == null) {
            return;
        }

        CallParticipant removed = callMap.remove(userId);
        if (callMap.isEmpty()) {
            activeCallParticipantsInRooms.remove(roomCode);
        }

        if (removed != null) {
            String resolvedName = StringUtils.hasText(displayName) ? displayName : removed.getUsername();
            log.info("User id {} left call in room {}", userId, roomCode);

            CallSignalingMessage userLeft = CallSignalingMessage.builder()
                    .type(CallSignalingMessage.SignalType.USER_LEFT)
                    .roomCode(roomCode)
                    .senderId(userId)
                    .senderName(resolvedName)
                    .timestamp(LocalDateTime.now().toString())
                    .build();
            messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/call", userLeft);

            if (callMap.isEmpty()) {
                CallSignalingMessage callEnded = CallSignalingMessage.builder()
                        .type(CallSignalingMessage.SignalType.CALL_ENDED)
                        .roomCode(roomCode)
                        .senderId(userId)
                        .timestamp(LocalDateTime.now().toString())
                        .build();
                messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/call", callEnded);
            }

            broadcastCallPresenceLocked(roomCode);
        }
    }

    private void broadcastPresenceLocked(String roomCode) {
        Map<Long, UserPresence> users = activeUsersInRooms.getOrDefault(roomCode, Collections.emptyMap());
        List<UserPresence> presenceList = new ArrayList<>(users.values());
        messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/presence", presenceList);
    }

    private void broadcastCallPresenceLocked(String roomCode) {
        Map<Long, CallParticipant> callMap = activeCallParticipantsInRooms.getOrDefault(roomCode, Collections.emptyMap());
        List<CallParticipant> participantList = new ArrayList<>(callMap.values());
        CallSignalingMessage presenceMsg = CallSignalingMessage.builder()
                .type(CallSignalingMessage.SignalType.CALL_PRESENCE)
                .roomCode(roomCode)
                .payload(participantList)
                .timestamp(LocalDateTime.now().toString())
                .build();
        messagingTemplate.convertAndSend("/topic/room/" + roomCode + "/call", presenceMsg);
    }

    private Object roomLock(String roomCode) {
        return roomLockStripes[(roomCode.hashCode() & 0x7fffffff) % LOCK_STRIPES];
    }

    private Object sessionLock(String sessionKey) {
        return sessionLockStripes[(sessionKey.hashCode() & 0x7fffffff) % LOCK_STRIPES];
    }

    private String normalizeRoomCode(String roomCode) {
        return roomCode.trim().toUpperCase(Locale.ROOT);
    }

    private void recordDisconnectedSessionLocked(String sessionId, long nowMs) {
        disconnectedSessions.put(sessionId, nowMs);
        if (disconnectedSessions.size() > MAX_DISCONNECT_TOMBSTONES
                || (disconnectOpCounter.incrementAndGet() % EVICTION_CHECK_INTERVAL) == 0) {
            evictStaleDisconnectedSessions(nowMs, sessionId);
        }
    }

    void evictStaleDisconnectedSessions(long nowMs) {
        evictStaleDisconnectedSessions(nowMs, null);
    }

    private void evictStaleDisconnectedSessions(long nowMs, String protectedSessionId) {
        disconnectedSessions.entrySet().removeIf(entry ->
                !entry.getKey().equals(protectedSessionId)
                        && (nowMs - entry.getValue()) > DISCONNECT_TOMBSTONE_TTL_MS
        );

        int overflow = disconnectedSessions.size() - MAX_DISCONNECT_TOMBSTONES;
        if (overflow > 0) {
            List<Map.Entry<String, Long>> oldest = disconnectedSessions.entrySet().stream()
                    .filter(entry -> !entry.getKey().equals(protectedSessionId))
                    .sorted(Map.Entry.comparingByValue())
                    .limit(overflow)
                    .toList();
            for (Map.Entry<String, Long> entry : oldest) {
                disconnectedSessions.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private boolean isSessionDisconnected(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        synchronized (sessionLock(sessionId)) {
            return isSessionDisconnectedLocked(sessionId);
        }
    }

    private boolean isSessionDisconnectedLocked(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return false;
        }
        Long disconnectedAt = disconnectedSessions.get(sessionId);
        if (disconnectedAt == null) {
            return false;
        }
        if ((System.currentTimeMillis() - disconnectedAt) > DISCONNECT_TOMBSTONE_TTL_MS) {
            disconnectedSessions.remove(sessionId, disconnectedAt);
            return false;
        }
        return true;
    }

    private void removeRoomUserSubscriptionIndex(String roomCode, Long userId, SubscriptionKey key) {
        Map<Long, Set<SubscriptionKey>> roomMap = roomUserSubscriptions.get(roomCode);
        if (roomMap == null) {
            return;
        }
        Set<SubscriptionKey> keys = roomMap.get(userId);
        if (keys != null) {
            keys.remove(key);
            if (keys.isEmpty()) {
                roomMap.remove(userId);
                if (roomMap.isEmpty()) {
                    roomUserSubscriptions.remove(roomCode);
                }
            }
        }
    }

    private void removeSessionSubscriptionLocked(String sessionId, SubscriptionKey key) {
        Set<SubscriptionKey> bySession = sessionSubscriptions.get(sessionId);
        if (bySession != null) {
            bySession.remove(key);
            if (bySession.isEmpty()) {
                sessionSubscriptions.remove(sessionId, bySession);
            }
        }
    }

    private void recordSessionIdentityLocked(String sessionKey, Long userId, String displayName) {
        sessionToUserId.put(sessionKey, userId);
        if (StringUtils.hasText(displayName)) {
            sessionToDisplayName.put(sessionKey, displayName);
        }
    }

    private void removeSessionRoomMappingLocked(Map<String, Set<String>> sessionMap, String sessionKey, String roomCode) {
        Set<String> rooms = sessionMap.get(sessionKey);
        if (rooms != null) {
            rooms.remove(roomCode);
            if (rooms.isEmpty()) {
                sessionMap.remove(sessionKey, rooms);
            }
        }
    }

    private void cleanupSessionIdentityIfUnusedLocked(String sessionKey) {
        Set<String> presence = sessionToPresenceRooms.get(sessionKey);
        Set<String> call = sessionToCallRooms.get(sessionKey);
        Set<SubscriptionKey> subs = sessionSubscriptions.get(sessionKey);
        if ((presence == null || presence.isEmpty())
                && (call == null || call.isEmpty())
                && (subs == null || subs.isEmpty())) {
            sessionToUserId.remove(sessionKey);
            sessionToDisplayName.remove(sessionKey);
        }
    }

    private boolean removeRoomSession(Map<String, Map<Long, Set<String>>> roomSessionMap,
                                      String roomCode,
                                      Long userId,
                                      String sessionKey) {
        Map<Long, Set<String>> userMap = roomSessionMap.get(roomCode);
        if (userMap == null) {
            return false;
        }
        Set<String> sessions = userMap.get(userId);
        if (sessions == null) {
            return false;
        }
        sessions.remove(sessionKey);
        if (sessions.isEmpty()) {
            userMap.remove(userId);
            if (userMap.isEmpty()) {
                roomSessionMap.remove(roomCode);
            }
            return false;
        }
        return true;
    }

    private void clearUserRoomSessions(Map<String, Map<Long, Set<String>>> roomSessionMap,
                                       Map<String, Set<String>> reverseIndex,
                                       String roomCode,
                                       Long userId) {
        Map<Long, Set<String>> userMap = roomSessionMap.get(roomCode);
        if (userMap == null) {
            return;
        }
        Set<String> sessions = userMap.remove(userId);
        if (userMap.isEmpty()) {
            roomSessionMap.remove(roomCode);
        }
        if (sessions != null) {
            for (String sessionKey : sessions) {
                synchronized (sessionLock(sessionKey)) {
                    removeSessionRoomMappingLocked(reverseIndex, sessionKey, roomCode);
                    cleanupSessionIdentityIfUnusedLocked(sessionKey);
                }
            }
        }
    }

    private void clearRoomSessionIndex(Map<Long, Set<String>> roomUsers,
                                       Map<String, Set<String>> reverseIndex,
                                       String roomCode) {
        if (roomUsers == null) {
            return;
        }
        for (Set<String> sessions : roomUsers.values()) {
            for (String sessionKey : sessions) {
                synchronized (sessionLock(sessionKey)) {
                    removeSessionRoomMappingLocked(reverseIndex, sessionKey, roomCode);
                    cleanupSessionIdentityIfUnusedLocked(sessionKey);
                }
            }
        }
    }

    Set<String> getTrackedPresenceRoomsForSession(String sessionKey) {
        synchronized (sessionLock(sessionKey)) {
            Set<String> rooms = sessionToPresenceRooms.get(sessionKey);
            return rooms != null ? Set.copyOf(rooms) : Collections.emptySet();
        }
    }

    Set<String> getTrackedCallRoomsForSession(String sessionKey) {
        synchronized (sessionLock(sessionKey)) {
            Set<String> rooms = sessionToCallRooms.get(sessionKey);
            return rooms != null ? Set.copyOf(rooms) : Collections.emptySet();
        }
    }

    int getRoomPresenceSessionCount(String rawRoomCode, Long userId) {
        String roomCode = normalizeRoomCode(rawRoomCode);
        synchronized (roomLock(roomCode)) {
            Map<Long, Set<String>> userMap = roomPresenceSessions.get(roomCode);
            if (userMap == null) {
                return 0;
            }
            Set<String> sessions = userMap.get(userId);
            return sessions != null ? sessions.size() : 0;
        }
    }

    int getDisconnectedTombstoneCount() {
        return disconnectedSessions.size();
    }

    private String resolveSessionKey(String sessionId, Long userId) {
        if (StringUtils.hasText(sessionId)) {
            return sessionId;
        }
        return "direct:" + userId;
    }

    private String resolveDisplayName(CustomUserDetails userDetails) {
        if (StringUtils.hasText(userDetails.getFullName())) {
            return userDetails.getFullName();
        }
        return userDetails.getUsername();
    }
}
