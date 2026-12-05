import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client';
import { isValidRoomCode, normalizeRoomCode } from '../utils/roomCode.js';
import {
  decodeJwtExpirationMs,
  getStoredToken,
  isJwtExpired
} from '../utils/authSession.js';
import { formatSafeErrorDetail } from '../utils/webrtcSignal.js';
import { sanitizeCursorColor } from '../utils/remoteCursors.js';

export { decodeJwtExpirationMs, isJwtExpired };

const MAX_PRECONNECT_FAILURES = 2;

function defaultTokenProvider() {
  return getStoredToken(globalThis.localStorage);
}

function redactSensitiveDebug(str) {
  if (typeof str !== 'string') {
    return str;
  }
  return str.replace(/(Authorization\s*:\s*Bearer\s+)[^\r\n]+/gi, '$1[REDACTED]');
}

export class WebSocketService {
  constructor(options = {}) {
    this.client = null;
    this.connected = false;
    this.subscriptions = new Map();
    this.currentRoomCode = null;
    this.currentUser = null;
    this.callSignalCallback = null;
    this.callSignalListeners = new Set();
    this.connectionSeq = 0;
    this.hasConnectedOnce = false;
    this.consecutiveConnectFailures = 0;
    this.terminatedByError = false;

    this.tokenProvider = options.tokenProvider || defaultTokenProvider;
    this.clientFactory = options.clientFactory || ((config) => new Client(config));
    this.webSocketFactory = options.webSocketFactory || ((url) => new SockJS(url));
    this.nowProvider = options.nowProvider || (() => Date.now());
  }

  setCallSignalCallback(callback) {
    this.callSignalCallback = callback || null;
  }

  addCallSignalListener(listener) {
    if (typeof listener !== 'function') {
      return () => {};
    }
    this.callSignalListeners.add(listener);
    return () => this.callSignalListeners.delete(listener);
  }

  isConnected() {
    return this.connected && this.client !== null;
  }

  getValidToken() {
    const raw = this.tokenProvider();
    if (typeof raw !== 'string') {
      return null;
    }
    const trimmed = raw.trim();
    if (!trimmed || isJwtExpired(trimmed, this.nowProvider())) {
      return null;
    }
    return trimmed;
  }

  clearSubscriptions() {
    this.subscriptions.forEach((sub) => {
      try {
        sub?.unsubscribe?.();
      } catch {
        // Ignore unsubscription error during teardown/reconnect
      }
    });
    this.subscriptions.clear();
  }

  stopReconnecting(targetClient = this.client) {
    if (!targetClient) {
      return;
    }
    try {
      targetClient.reconnectDelay = 0;
      targetClient.deactivate();
    } catch {
      // Ignore deactivation error
    }
    if (targetClient === this.client) {
      this.connected = false;
    }
  }

  connect(roomCode, user, callbacks = {}) {
    const canonicalRoom = normalizeRoomCode(roomCode);
    if (!isValidRoomCode(canonicalRoom) || !user) {
      console.warn('WebSocket connect aborted: invalid roomCode or missing user');
      return false;
    }

    // Avoid reconnect churn if already connected to the same canonical room
    if (this.client && this.connected && this.currentRoomCode === canonicalRoom) {
      return true;
    }

    const initialToken = this.getValidToken();
    if (!initialToken) {
      const authMessage = 'Authentication token missing or expired. Please log in again.';
      callbacks.onAuthError?.(authMessage);
      callbacks.onError?.({ headers: { message: 'Unauthorized: Missing or expired token' }, body: authMessage });
      return false;
    }

    if (this.client) {
      this.disconnect();
    }

    this.currentRoomCode = canonicalRoom;
    this.currentUser = user;
    this.hasConnectedOnce = false;
    this.consecutiveConnectFailures = 0;
    this.terminatedByError = false;
    const seq = ++this.connectionSeq;

    // Never include JWTs in WebSocket URLs or query parameters
    const wsUrl = import.meta.env?.VITE_WS_BASE_URL || '/ws';

    const client = this.clientFactory({
      webSocketFactory: () => this.webSocketFactory(wsUrl),
      connectHeaders: {
        Authorization: `Bearer ${initialToken}`
      },
      reconnectDelay: 4000,
      heartbeatIncoming: 4000,
      heartbeatOutgoing: 4000,
      beforeConnect: async (stompClient) => {
        const activeClient = stompClient || client;
        const isStaleAttempt = () => seq !== this.connectionSeq || this.terminatedByError;
        if (isStaleAttempt()) {
          this.stopReconnecting(activeClient);
          return;
        }

        const latestToken = this.getValidToken();
        if (!latestToken) {
          this.terminatedByError = true;
          this.stopReconnecting(activeClient);
          const msg = 'Your session has expired. Please log in again.';
          callbacks.onAuthError?.(msg);
          callbacks.onError?.({ headers: { message: 'Unauthorized: Expired token' }, body: msg });
          return;
        }

        activeClient.connectHeaders = {
          Authorization: `Bearer ${latestToken}`
        };

        // On reconnect after connection drop, re-verify active room membership read-only
        if (this.hasConnectedOnce && typeof callbacks.ensureMembership === 'function') {
          try {
            await callbacks.ensureMembership(canonicalRoom);
            if (isStaleAttempt()) {
              this.stopReconnecting(activeClient);
              return;
            }
          } catch (err) {
            if (isStaleAttempt()) {
              this.stopReconnecting(activeClient);
              return;
            }
            const status = err?.response?.status;
            const isTransientNetworkError = !status || status >= 500;
            if (isTransientNetworkError) {
              // Keep STOMP reconnect loop active for brief Wi-Fi/gateway outages; backend
              // authoritatively checks membership once connectivity recovers.
              callbacks.onReconnectWaiting?.(err);
              return;
            }

            this.terminatedByError = true;
            this.stopReconnecting(activeClient);
            if (status === 401) {
              callbacks.onAuthError?.('Your session has expired. Please log in again.');
            } else {
              callbacks.onMembershipError?.('Collaboration room membership is no longer active.');
            }
          }
        }
      },
      debug: (str) => {
        if (import.meta.env?.DEV) {
          console.debug('[STOMP]', redactSensitiveDebug(str));
        }
      },
      onConnect: () => {
        if (seq !== this.connectionSeq || this.terminatedByError) {
          this.stopReconnecting(client);
          return;
        }

        this.connected = true;
        this.hasConnectedOnce = true;
        this.consecutiveConnectFailures = 0;

        // Clear any prior subscription handles before registering fresh room subscriptions
        this.clearSubscriptions();

        // 1. Subscribe to Chat
        if (callbacks.onChatMessage) {
          const chatSub = client.subscribe(`/topic/room/${canonicalRoom}/chat`, (message) => {
            try {
              const body = JSON.parse(message.body);
              callbacks.onChatMessage(body);
            } catch (e) {
              console.error('Failed to parse chat message:', formatSafeErrorDetail(e));
            }
          });
          this.subscriptions.set('chat', chatSub);
        }

        // 2. Subscribe to Code synchronization
        if (callbacks.onCodeSync) {
          const codeSub = client.subscribe(`/topic/room/${canonicalRoom}/code`, (message) => {
            try {
              const body = JSON.parse(message.body);
              callbacks.onCodeSync(body);
            } catch (e) {
              console.error('Failed to parse code sync message:', formatSafeErrorDetail(e));
            }
          });
          this.subscriptions.set('code', codeSub);
        }

        // 3. Subscribe to Cursor updates
        if (callbacks.onCursorMove) {
          const cursorSub = client.subscribe(`/topic/room/${canonicalRoom}/cursor`, (message) => {
            try {
              const body = JSON.parse(message.body);
              callbacks.onCursorMove(body);
            } catch (e) {
              console.error('Failed to parse cursor message:', formatSafeErrorDetail(e));
            }
          });
          this.subscriptions.set('cursor', cursorSub);
        }

        // 4. Subscribe to Presence list
        if (callbacks.onPresenceUpdate) {
          const presenceSub = client.subscribe(`/topic/room/${canonicalRoom}/presence`, (message) => {
            try {
              const body = JSON.parse(message.body);
              callbacks.onPresenceUpdate(body);
            } catch (e) {
              console.error('Failed to parse presence update:', formatSafeErrorDetail(e));
            }
          });
          this.subscriptions.set('presence', presenceSub);
        }

        // 5. Subscribe to room-wide Call presence/media updates AND private user-queue WebRTC signaling
        const dispatchCallSignal = (message) => {
          try {
            const body = JSON.parse(message.body);
            if (this.callSignalCallback) {
              this.callSignalCallback(body);
            }
            this.callSignalListeners.forEach((listener) => {
              try {
                listener(body);
              } catch (err) {
                console.error('Call signal listener error:', formatSafeErrorDetail(err));
              }
            });
            if (callbacks.onCallSignal) {
              callbacks.onCallSignal(body);
            }
          } catch (e) {
            console.error('Failed to parse WebRTC call signal:', formatSafeErrorDetail(e));
          }
        };

        const callSub = client.subscribe(`/topic/room/${canonicalRoom}/call`, dispatchCallSignal);
        this.subscriptions.set('call', callSub);

        const userCallSub = client.subscribe(`/user/queue/room/${canonicalRoom}/call`, dispatchCallSignal);
        this.subscriptions.set('callUser', userCallSub);

        callbacks.onConnected?.();

        // Announce live presence after subscriptions are active
        this.sendJoin(canonicalRoom, user);
      },
      onStompError: (frame) => {
        if (seq !== this.connectionSeq) {
          return;
        }
        const errMsg = String(frame?.headers?.message || 'STOMP connection error');
        const lower = errMsg.toLowerCase();
        const isAuthFailure = lower.includes('unauthorized')
          || lower.includes('authentication')
          || lower.includes('token')
          || lower.includes('expired');
        const isMembershipFailure = lower.includes('forbidden')
          || lower.includes('membership')
          || lower.includes('not permitted');

        if (isAuthFailure || isMembershipFailure) {
          this.terminatedByError = true;
          this.clearSubscriptions();
          this.stopReconnecting(client);
          if (isAuthFailure) {
            callbacks.onAuthError?.('WebSocket authentication failed. Please log in again.');
          } else {
            callbacks.onMembershipError?.('Access to this collaboration room was denied or revoked.');
          }
        }
        callbacks.onError?.(frame);
      },
      onWebSocketClose: () => {
        if (seq !== this.connectionSeq) {
          return;
        }
        this.connected = false;
        this.clearSubscriptions();

        if (!this.hasConnectedOnce && !this.terminatedByError) {
          this.consecutiveConnectFailures += 1;
          if (this.consecutiveConnectFailures >= MAX_PRECONNECT_FAILURES) {
            this.terminatedByError = true;
            this.stopReconnecting(client);
            callbacks.onTransportError?.('Could not reach the collaboration server. Please check your connection and try again.');
          }
        }

        callbacks.onDisconnected?.();
      }
    });

    this.client = client;

    try {
      this.client.activate();
      return true;
    } catch (err) {
      console.error('Error activating STOMP client:', formatSafeErrorDetail(err));
      return false;
    }
  }

  sendJoin(roomCode, user) {
    if (!this.client || !this.connected) return false;
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    const targetUser = user || this.currentUser;
    if (!isValidRoomCode(targetRoom) || !targetUser) return false;

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/join`,
        body: JSON.stringify({
          userId: targetUser.id || targetUser.userId,
          username: targetUser.fullName || targetUser.email || 'Developer',
          status: 'ONLINE'
        })
      });
      return true;
    } catch (e) {
      console.error('Failed to send join message:', formatSafeErrorDetail(e));
      return false;
    }
  }

  sendLeave(roomCode, user) {
    if (!this.client || !this.connected) return false;
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    const targetUser = user || this.currentUser;
    if (!isValidRoomCode(targetRoom) || !targetUser) return false;

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/leave`,
        body: JSON.stringify({
          userId: targetUser.id || targetUser.userId,
          username: targetUser.fullName || targetUser.email || 'Developer'
        })
      });
      return true;
    } catch (e) {
      console.error('Failed to send leave message:', formatSafeErrorDetail(e));
      return false;
    }
  }

  /**
   * Flexible Chat sender accepting either:
   *   sendChatMessage(roomCode, user, content)
   *   sendChatMessage(roomCode, content, senderId, senderName)
   */
  sendChatMessage(roomCode, arg2, arg3, arg4) {
    if (!this.client || !this.connected) {
      console.warn('Cannot send chat message: WebSocket not connected');
      return false;
    }

    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom)) {
      console.warn('Cannot send chat message: invalid or missing roomCode');
      return false;
    }

    let content = '';
    let sender = 'Anonymous';
    let senderId = null;

    if (typeof arg2 === 'object' && arg2 !== null) {
      sender = arg2.fullName || arg2.username || arg2.email || 'Developer';
      senderId = arg2.id || arg2.userId || null;
      content = typeof arg3 === 'string' ? arg3 : '';
    } else if (typeof arg2 === 'string') {
      content = arg2;
      senderId = typeof arg3 === 'number' || typeof arg3 === 'string' ? arg3 : (this.currentUser?.id || this.currentUser?.userId);
      sender = typeof arg4 === 'string' ? arg4 : (this.currentUser?.fullName || this.currentUser?.email || 'Developer');
    }

    if (!content || !content.trim()) {
      return false;
    }

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/chat`,
        body: JSON.stringify({
          type: 'CHAT',
          roomCode: targetRoom,
          sender,
          senderId: senderId ? Number(senderId) : null,
          content: content.trim()
        })
      });
      return true;
    } catch (err) {
      console.error('Failed to send chat message:', formatSafeErrorDetail(err));
      return false;
    }
  }

  sendChat(roomCode, userOrContent, contentOrSenderId, senderName) {
    return this.sendChatMessage(roomCode, userOrContent, contentOrSenderId, senderName);
  }

  sendCodeSync(roomCode, arg2, arg3, arg4, arg5) {
    if (!this.client || !this.connected) return false;

    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom)) return false;

    let user = this.currentUser;
    let fileId = null;
    let content = '';
    let sequence = null;

    if (typeof arg2 === 'object' && arg2 !== null) {
      user = arg2;
      fileId = arg3;
      content = arg4;
      sequence = arg5 ?? null;
    } else {
      fileId = arg2;
      content = arg3;
      if (typeof arg4 === 'object' && arg4 !== null) {
        user = arg4;
        sequence = arg5 ?? null;
      } else {
        sequence = arg4 ?? null;
      }
    }

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/code`,
        body: JSON.stringify({
          type: 'CODE_CHANGE',
          roomCode: targetRoom,
          fileId: fileId ? Number(fileId) : null,
          sender: user?.fullName || user?.email || 'Collaborator',
          senderId: user?.id || user?.userId ? Number(user.id || user.userId) : null,
          content: content || '',
          ...(sequence != null && Number.isFinite(Number(sequence)) ? { sequence: Number(sequence) } : {})
        })
      });
      return true;
    } catch (err) {
      console.error('Failed to sync code:', formatSafeErrorDetail(err));
      return false;
    }
  }

  sendCursorMove(roomCode, arg2, arg3, arg4, arg5, arg6) {
    if (!this.client || !this.connected) return false;

    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom)) return false;

    let user = this.currentUser;
    let fileId = null;
    let lineNumber = 1;
    let column = 1;
    let userColor = null;

    if (typeof arg2 === 'object' && arg2 !== null) {
      user = arg2;
      fileId = arg3;
      lineNumber = arg4;
      column = arg5;
      userColor = arg6;
    } else {
      fileId = arg2;
      lineNumber = arg3;
      column = arg4;
      if (typeof arg5 === 'object' && arg5 !== null) {
        user = arg5;
      } else if (arg5) {
        user = { id: arg5, fullName: arg6 };
      }
    }

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/cursor`,
        body: JSON.stringify({
          type: 'CURSOR_MOVE',
          roomCode: targetRoom,
          fileId: fileId ? Number(fileId) : null,
          sender: user?.fullName || user?.email || 'Collaborator',
          senderId: user?.id || user?.userId ? Number(user.id || user.userId) : null,
          lineNumber: lineNumber || 1,
          column: column || 1,
          userColor: sanitizeCursorColor(userColor)
        })
      });
      return true;
    } catch (err) {
      console.error('Failed to broadcast cursor:', formatSafeErrorDetail(err));
      return false;
    }
  }

  sendCallSignal(roomCode, signalMessage) {
    if (!this.client || !this.connected) return false;
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom) || !signalMessage) return false;

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/call/signal`,
        body: JSON.stringify({
          ...signalMessage,
          roomCode: targetRoom
        })
      });
      return true;
    } catch (e) {
      console.error('Failed to send WebRTC call signal:', formatSafeErrorDetail(e));
      return false;
    }
  }

  sendCallJoin(roomCode, participant) {
    if (!this.client || !this.connected) return false;
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom)) return false;

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/call/join`,
        body: JSON.stringify(participant || {})
      });
      return true;
    } catch (e) {
      console.error('Failed to send call join:', formatSafeErrorDetail(e));
      return false;
    }
  }

  sendCallLeave(roomCode, participant) {
    if (!this.client || !this.connected) return false;
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    if (!isValidRoomCode(targetRoom)) return false;

    try {
      this.client.publish({
        destination: `/app/room/${targetRoom}/call/leave`,
        body: JSON.stringify(participant || {})
      });
      return true;
    } catch (e) {
      console.error('Failed to send call leave:', formatSafeErrorDetail(e));
      return false;
    }
  }

  disconnect(roomCode, user) {
    const targetRoom = normalizeRoomCode(roomCode || this.currentRoomCode);
    const targetUser = user || this.currentUser;

    // Invalidate any pending async callbacks from this connection sequence
    this.connectionSeq += 1;

    if (isValidRoomCode(targetRoom) && targetUser && this.connected) {
      this.sendLeave(targetRoom, targetUser);
    }

    this.clearSubscriptions();

    if (this.client) {
      this.stopReconnecting(this.client);
      this.client = null;
    }
    this.connected = false;
    this.hasConnectedOnce = false;
    this.consecutiveConnectFailures = 0;
    this.terminatedByError = false;
    this.currentRoomCode = null;
    this.currentUser = null;
  }
}

export const websocketService = new WebSocketService();
export default websocketService;
