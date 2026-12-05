const ROOM_CODE_PATTERN = /^[A-Za-z0-9_-]{1,32}$/;

/**
 * Normalizes a collaboration room code to the backend canonical uppercase format.
 */
export function normalizeRoomCode(roomCode) {
  if (typeof roomCode !== 'string') {
    return '';
  }
  return roomCode.trim().toUpperCase();
}

/**
 * Validates a room code against the backend StompDestinationPolicy format.
 */
export function isValidRoomCode(roomCode) {
  const normalized = normalizeRoomCode(roomCode);
  return ROOM_CODE_PATTERN.test(normalized);
}
