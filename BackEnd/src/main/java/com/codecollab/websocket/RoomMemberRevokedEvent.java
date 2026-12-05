package com.codecollab.websocket;

/**
 * Application event published after an HTTP room leave commits and deactivates
 * a user's persistent CollaborationRoomMember record.
 */
public record RoomMemberRevokedEvent(String roomCode, Long userId) {
}
