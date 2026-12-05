import api from './api.js';
import { isValidRoomCode, normalizeRoomCode } from '../utils/roomCode.js';

function requireNormalizedRoomCode(roomCode) {
  const normalized = normalizeRoomCode(roomCode);
  if (!isValidRoomCode(normalized)) {
    throw new Error('Invalid collaboration room code');
  }
  return normalized;
}

export function createRoomService(httpClient = api) {
  return {
    async createOrGetRoom(projectId) {
      const res = await httpClient.post('/rooms', { projectId });
      return res.data;
    },

    async getRoom(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.get(`/rooms/${normalized}`);
      return res.data;
    },

    async joinRoom(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.post(`/rooms/${normalized}/join`);
      return res.data;
    },

    async getRoomProject(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.get(`/rooms/${normalized}/project`);
      return res.data;
    },

    async getRoomFiles(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.get(`/rooms/${normalized}/files`);
      return res.data;
    },

    async leaveRoom(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.post(`/rooms/${normalized}/leave`);
      return res.data;
    },

    async verifyMembership(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      // Read-only authenticated membership check; never mutates DB membership or reactivates left users.
      await httpClient.get(`/rooms/${normalized}/call/participants`);
      return true;
    },

    /**
     * Explicit-close helper using fetch keepalive; EditorPage intentionally relies on
     * SessionDisconnectEvent on pagehide so browser reloads do not revoke DB membership.
     */
    leaveRoomKeepalive(roomCode, tokenProvider) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const token = typeof tokenProvider === 'function'
        ? tokenProvider()
        : globalThis.localStorage?.getItem('token');
      if (!token || typeof globalThis.fetch !== 'function') {
        return false;
      }
      const apiBase = import.meta.env?.VITE_API_BASE_URL || '/api';
      globalThis.fetch(`${apiBase}/rooms/${normalized}/leave`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${token}`,
          'Content-Type': 'application/json'
        },
        keepalive: true
      }).catch(() => {});
      return true;
    },

    async closeRoom(roomCode) {
      const normalized = requireNormalizedRoomCode(roomCode);
      const res = await httpClient.delete(`/rooms/${normalized}`);
      return res.data;
    }
  };
}

export const roomService = createRoomService(api);
