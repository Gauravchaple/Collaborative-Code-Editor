import api from './api.js';
import { isValidRoomCode, normalizeRoomCode } from '../utils/roomCode.js';

export function createCallService(httpClient = api) {
  return {
    /**
     * Fetch currently active call participants for an authorized room
     */
    async getCallParticipants(roomCode) {
      const normalized = normalizeRoomCode(roomCode);
      if (!isValidRoomCode(normalized)) {
        return [];
      }
      try {
        const res = await httpClient.get(`/rooms/${normalized}/call/participants`);
        return Array.isArray(res.data) ? res.data : [];
      } catch (err) {
        console.warn('Could not fetch active call participants:', err?.response?.status || err?.message);
        return [];
      }
    }
  };
}

export const callService = createCallService(api);

export const SignalType = {
  JOIN_CALL: 'JOIN_CALL',
  LEAVE_CALL: 'LEAVE_CALL',
  OFFER: 'OFFER',
  ANSWER: 'ANSWER',
  ICE_CANDIDATE: 'ICE_CANDIDATE',
  USER_JOINED: 'USER_JOINED',
  USER_LEFT: 'USER_LEFT',
  CALL_STARTED: 'CALL_STARTED',
  CALL_ENDED: 'CALL_ENDED',
  MEDIA_STATE_CHANGED: 'MEDIA_STATE_CHANGED',
  CALL_PRESENCE: 'CALL_PRESENCE'
};
