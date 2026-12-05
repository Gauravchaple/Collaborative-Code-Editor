package com.codecollab.websocket;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class CollaborationSessionServiceConcurrencyTest {

    private CollaborationSessionService sessionService;

    @BeforeEach
    void setUp() {
        sessionService = new CollaborationSessionService(mock(SimpMessagingTemplate.class));
    }

    private SessionDisconnectEvent disconnectEvent(String sessionId, CloseStatus status) {
        Message<byte[]> msg = MessageBuilder.withPayload(new byte[0]).build();
        return new SessionDisconnectEvent(this, msg, sessionId, status);
    }

    @Test
    @DisplayName("Simultaneous joinRoom/joinCall/subscribe and disconnect never leave ghost sessions")
    void testSimultaneousJoinAndDisconnectLeavesZeroGhostState() throws Exception {
        int iterations = 60;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < iterations; i++) {
                String sessionId = "race-sess-" + i;
                String roomCode = "CC-RACE" + (i % 7);
                long userId = 100L + i;
                String displayName = "User" + i;
                CountDownLatch startGate = new CountDownLatch(1);
                AtomicReference<Throwable> failure = new AtomicReference<>();

                Future<?> joinTask = pool.submit(() -> {
                    try {
                        startGate.await();
                        sessionService.authorizeAndRegisterSubscription(
                                roomCode, userId, sessionId, "sub-1", () -> true);
                        sessionService.joinRoom(roomCode, userId, displayName, null, sessionId);
                        sessionService.joinCall(roomCode, userId, displayName, true, true, false, sessionId);
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                });

                Future<?> disconnectTask = pool.submit(() -> {
                    try {
                        startGate.await();
                        sessionService.handleSessionDisconnect(disconnectEvent(sessionId, CloseStatus.NORMAL));
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                });

                startGate.countDown();
                joinTask.get(5, TimeUnit.SECONDS);
                disconnectTask.get(5, TimeUnit.SECONDS);
                assertNull(failure.get());

                // Run disconnect one extra time to guarantee idempotency if join finished before first disconnect snapshot
                // No: if join ran AFTER tombstone was set, join aborted; if BEFORE, first disconnect cleaned it up!
                assertTrue(
                        sessionService.getActiveUsers(roomCode).stream().noneMatch(u -> u.getUserId().equals(userId)),
                        "Ghost user found in room " + roomCode + " after concurrent disconnect for " + sessionId
                );
                assertFalse(
                        sessionService.isUserInCall(roomCode, userId),
                        "Ghost caller found in room " + roomCode + " after concurrent disconnect for " + sessionId
                );
                assertFalse(sessionService.isSubscriptionAuthorized(sessionId, "sub-1", roomCode));
                assertTrue(sessionService.getTrackedPresenceRoomsForSession(sessionId).isEmpty());
                assertTrue(sessionService.getTrackedCallRoomsForSession(sessionId).isEmpty());
                assertEquals(0, sessionService.getRoomPresenceSessionCount(roomCode, userId));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Multi-room operations across distinct room stripes maintain reverse-index consistency and clean up completely")
    void testMultiRoomReverseIndexConsistencyUnderConcurrency() throws Exception {
        String sessionId = "multi-room-sess";
        long userId = 77L;
        int roomCount = 12;
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<?>> tasks = new ArrayList<>();

            for (int r = 0; r < roomCount; r++) {
                String roomCode = "CC-MULTI" + r;
                String subId = "sub-" + r;
                tasks.add(pool.submit(() -> {
                    try {
                        gate.await();
                        assertTrue(sessionService.authorizeAndRegisterSubscription(
                                roomCode, userId, sessionId, subId, () -> true));
                        sessionService.joinRoom(roomCode, userId, "Alice", null, sessionId);
                        sessionService.joinCall(roomCode, userId, "Alice", true, false, false, sessionId);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        fail(e);
                    }
                }));
            }

            gate.countDown();
            for (Future<?> f : tasks) {
                f.get(5, TimeUnit.SECONDS);
            }

            assertEquals(roomCount, sessionService.getTrackedPresenceRoomsForSession(sessionId).size());
            assertEquals(roomCount, sessionService.getTrackedCallRoomsForSession(sessionId).size());

            // Disconnect session once and repeat disconnect for idempotency
            SessionDisconnectEvent disconnect = disconnectEvent(sessionId, CloseStatus.NORMAL);
            sessionService.handleSessionDisconnect(disconnect);
            sessionService.handleSessionDisconnect(disconnect);

            assertTrue(sessionService.getTrackedPresenceRoomsForSession(sessionId).isEmpty());
            assertTrue(sessionService.getTrackedCallRoomsForSession(sessionId).isEmpty());

            for (int r = 0; r < roomCount; r++) {
                String roomCode = "CC-MULTI" + r;
                assertTrue(sessionService.getActiveUsers(roomCode).isEmpty());
                assertFalse(sessionService.isUserInCall(roomCode, userId));
                assertEquals(0, sessionService.getActiveSubscriptionCountForRoom(roomCode));
                assertEquals(0, sessionService.getRoomPresenceSessionCount(roomCode, userId));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Disconnecting an older session does not remove a newer active session for the same user")
    void testOlderDisconnectDoesNotRemoveNewerActiveSession() throws Exception {
        String roomCode = "CC-MULTISESS";
        long userId = 55L;
        String oldSession = "sess-old";
        String newSession = "sess-new";

        sessionService.joinRoom(roomCode, userId, "Bob", null, oldSession);
        sessionService.joinCall(roomCode, userId, "Bob", true, true, false, oldSession);

        sessionService.joinRoom(roomCode, userId, "Bob", null, newSession);
        sessionService.joinCall(roomCode, userId, "Bob", true, true, false, newSession);

        assertEquals(2, sessionService.getRoomPresenceSessionCount(roomCode, userId));

        sessionService.handleSessionDisconnect(disconnectEvent(oldSession, CloseStatus.GOING_AWAY));

        assertEquals(1, sessionService.getRoomPresenceSessionCount(roomCode, userId));
        assertEquals(1, sessionService.getActiveUsers(roomCode).size());
        assertTrue(sessionService.isUserInCall(roomCode, userId));
        assertEquals(java.util.Set.of(roomCode), sessionService.getTrackedPresenceRoomsForSession(newSession));
        assertTrue(sessionService.getTrackedPresenceRoomsForSession(oldSession).isEmpty());
    }

    @Test
    @DisplayName("Stale disconnect tombstones are evicted after TTL and total tombstones remain bounded")
    void testDisconnectedTombstonesEvictedAndBounded() {
        int excessCount = CollaborationSessionService.MAX_DISCONNECT_TOMBSTONES + 50;
        for (int i = 0; i < excessCount; i++) {
            sessionService.handleSessionDisconnect(disconnectEvent("tomb-" + i, CloseStatus.NORMAL));
        }
        assertTrue(sessionService.getDisconnectedTombstoneCount() <= CollaborationSessionService.MAX_DISCONNECT_TOMBSTONES,
                "Tombstone cache must stay bounded at MAX_DISCONNECT_TOMBSTONES");

        sessionService.evictStaleDisconnectedSessions(
                System.currentTimeMillis() + CollaborationSessionService.DISCONNECT_TOMBSTONE_TTL_MS + 1000L
        );
        assertEquals(0, sessionService.getDisconnectedTombstoneCount());
    }
}
