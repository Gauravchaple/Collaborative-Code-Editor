package com.codecollab.websocket;

/**
 * Application event published when an active collaboration room is closed
 * so in-memory WebSocket presence, call, and session state can be cleaned up consistently.
 */
public record RoomClosedEvent(String roomCode) {
}
