import { isValidRoomCode, normalizeRoomCode } from './roomCode.js';

/**
 * Formats user-friendly room membership / authentication error messages for 401/403/404/network failures.
 */
export function formatRoomError(err, fallback = 'Failed to join collaboration room') {
  const status = err?.response?.status;
  const serverMessage = err?.response?.data?.message;

  if (status === 401) {
    return 'Your session has expired. Please log in again.';
  }
  if (status === 403) {
    return serverMessage || 'You do not have permission to access this collaboration room.';
  }
  if (status === 404 || status === 400) {
    return serverMessage || 'Collaboration room was not found or is no longer active.';
  }
  if (err?.code === 'ERR_NETWORK' || (!err?.response && err?.message === 'Network Error')) {
    return 'Network error while contacting collaboration server. Please verify your connection.';
  }
  return serverMessage || err?.message || fallback;
}

/**
 * Initializes owner room membership:
 *   1. createOrGetRoom(projectId)
 *   2. normalize room code
 *   3. explicitly join via POST /api/rooms/{roomCode}/join before WebSocket connect/subscribe
 */
export async function joinOwnerRoom({ projectId, roomApi, joinDedupMap }) {
  const createRes = await roomApi.createOrGetRoom(projectId);
  if (!createRes?.success || !createRes?.data?.roomCode) {
    throw new Error(createRes?.message || 'Could not initialize collaboration room');
  }

  const canonicalCode = normalizeRoomCode(createRes.data.roomCode);
  if (!isValidRoomCode(canonicalCode)) {
    throw new Error('Received invalid collaboration room code from server');
  }

  const joinRes = await joinRoomOnce(canonicalCode, roomApi, joinDedupMap);
  return {
    roomCode: canonicalCode,
    roomData: joinRes?.data || createRes.data
  };
}

/**
 * Initializes guest room membership:
 *   1. validate & normalize room code
 *   2. explicitly join via POST /api/rooms/{roomCode}/join before loading or WebSocket connect/subscribe
 */
export async function joinGuestRoom({ roomCode, roomApi, joinDedupMap }) {
  const canonicalCode = normalizeRoomCode(roomCode);
  if (!isValidRoomCode(canonicalCode)) {
    const err = new Error('Invalid collaboration room code');
    err.response = { status: 400, data: { message: 'Invalid collaboration room code' } };
    throw err;
  }

  const joinRes = await joinRoomOnce(canonicalCode, roomApi, joinDedupMap);
  if (!joinRes?.success || !joinRes?.data) {
    throw new Error(joinRes?.message || 'Failed to join collaboration room');
  }

  return {
    roomCode: normalizeRoomCode(joinRes.data.roomCode || canonicalCode),
    roomData: joinRes.data
  };
}

/**
 * Loads project metadata and project files through room-scoped endpoints once room membership
 * is established. For owners opening /editor/:projectId directly, falls back to owner REST APIs
 * only if room creation/join fails so solo editing remains resilient.
 */
export async function loadWorkspaceData({
  projectId,
  paramRoomCode,
  roomApi,
  projectApi,
  fileApi,
  joinDedupMap
}) {
  if (paramRoomCode) {
    const joined = await joinGuestRoom({
      roomCode: paramRoomCode,
      roomApi,
      joinDedupMap
    });
    const joinedRoomCode = joined.roomCode;

    try {
      const [projRes, filesRes] = await Promise.all([
        roomApi.getRoomProject(joinedRoomCode),
        roomApi.getRoomFiles(joinedRoomCode)
      ]);
      return {
        joinedRoomCode,
        project: projRes?.success ? projRes.data : null,
        files: filesRes?.success && Array.isArray(filesRes.data) ? filesRes.data : [],
        roomError: null
      };
    } catch (err) {
      joinDedupMap?.delete(joinedRoomCode);
      try {
        await roomApi.leaveRoom(joinedRoomCode);
      } catch {
        // Ignore cleanup failure after workspace load failure
      }
      throw err;
    }
  }

  let joinedRoomCode = '';
  let roomError = null;
  if (projectId) {
    try {
      const ownerJoined = await joinOwnerRoom({
        projectId,
        roomApi,
        joinDedupMap
      });
      joinedRoomCode = ownerJoined.roomCode;
    } catch (err) {
      roomError = err;
    }

    if (joinedRoomCode) {
      const [projRes, filesRes] = await Promise.all([
        roomApi.getRoomProject(joinedRoomCode),
        roomApi.getRoomFiles(joinedRoomCode)
      ]);
      return {
        joinedRoomCode,
        project: projRes?.success ? projRes.data : null,
        files: filesRes?.success && Array.isArray(filesRes.data) ? filesRes.data : [],
        roomError: null
      };
    }

    const [projRes, filesRes] = await Promise.all([
      projectApi.getProject(projectId),
      fileApi.getProjectFiles(projectId)
    ]);
    return {
      joinedRoomCode: '',
      project: projRes?.success ? projRes.data : null,
      files: filesRes?.success && Array.isArray(filesRes.data) ? filesRes.data : [],
      roomError
    };
  }

  return {
    joinedRoomCode: '',
    project: null,
    files: [],
    roomError: null
  };
}

/**
 * Deduplicates concurrent or repeated HTTP join calls for the same canonical roomCode.
 */
export async function joinRoomOnce(roomCode, roomApi, joinDedupMap) {
  const canonicalCode = normalizeRoomCode(roomCode);
  if (!joinDedupMap) {
    return roomApi.joinRoom(canonicalCode);
  }

  if (joinDedupMap.has(canonicalCode)) {
    return joinDedupMap.get(canonicalCode);
  }

  const promise = Promise.resolve().then(() => roomApi.joinRoom(canonicalCode));
  joinDedupMap.set(canonicalCode, promise);
  try {
    return await promise;
  } catch (err) {
    joinDedupMap.delete(canonicalCode);
    throw err;
  }
}

/**
 * Coordinates clean room exit in strict order:
 *   1. leave active WebRTC call (if in call) while STOMP is still connected
 *   2. send STOMP /leave, unsubscribe all subscriptions, and deactivate STOMP client
 *   3. call HTTP POST /api/rooms/{roomCode}/leave to revoke persistent membership (with transient retry)
 *
 * Returns { left, httpLeaveCompleted, error } so callers never silently mark the room exited if
 * persistent DB membership could not be deactivated.
 */
export async function exitRoomSession({
  roomCode,
  user,
  beforeWsDisconnect,
  webrtcLeave,
  wsDisconnect,
  leaveRoomApi,
  joinDedupMap,
  maxLeaveRetries = 1
}) {
  const canonicalCode = normalizeRoomCode(roomCode);

  if (typeof beforeWsDisconnect === 'function') {
    try {
      beforeWsDisconnect(canonicalCode);
    } catch (err) {
      console.warn('Error flushing pending collaboration updates before room exit:', err?.message || err);
    }
  }

  if (typeof webrtcLeave === 'function') {
    try {
      webrtcLeave();
    } catch (err) {
      console.warn('Error leaving call during room exit:', err?.message || err);
    }
  }

  if (typeof wsDisconnect === 'function') {
    try {
      wsDisconnect(canonicalCode, user);
    } catch (err) {
      console.warn('Error disconnecting WebSocket during room exit:', err?.message || err);
    }
  }

  if (canonicalCode && isValidRoomCode(canonicalCode) && typeof leaveRoomApi === 'function') {
    let lastErr = null;
    for (let attempt = 0; attempt <= maxLeaveRetries; attempt += 1) {
      try {
        await leaveRoomApi(canonicalCode);
        joinDedupMap?.delete(canonicalCode);
        return { left: true, httpLeaveCompleted: true, error: null };
      } catch (err) {
        lastErr = err;
        const status = err?.response?.status;
        // If the room was already closed/deleted on the server, treat local cleanup as complete.
        if (status === 404 || status === 410) {
          joinDedupMap?.delete(canonicalCode);
          return { left: true, httpLeaveCompleted: true, error: null };
        }
        const isTransient = !status || status >= 500;
        if (!isTransient || attempt >= maxLeaveRetries) {
          break;
        }
      }
    }

    console.warn('HTTP room leave failed:', lastErr?.response?.status || lastErr?.message);
    return { left: false, httpLeaveCompleted: false, error: lastErr };
  }

  joinDedupMap?.delete(canonicalCode);
  return { left: true, httpLeaveCompleted: false, error: null };
}

/**
 * Coordinates WebSocket / JWT authentication failure cleanup:
 * ensures AuthContext logout runs BEFORE navigating to /login so PublicOnlyRoute
 * does not bounce the still-authenticated state back to /dashboard.
 */
export function performAuthErrorRedirect({
  authRedirectedRef,
  isInCall,
  leaveCall,
  clearState,
  logout,
  navigate
}) {
  if (authRedirectedRef?.current) {
    return false;
  }
  if (authRedirectedRef) {
    authRedirectedRef.current = true;
  }

  clearState?.();
  if (isInCall && typeof leaveCall === 'function') {
    leaveCall();
  }
  logout?.();
  navigate?.('/login', { replace: true });
  return true;
}

/**
 * Safely formats an authentication or network error for logging without
 * exposing AxiosError internals such as Authorization request headers.
 */
export function formatSafeAuthErrorDetail(err) {
  const status = err?.response?.status;
  if (status) {
    return `HTTP ${status}`;
  }
  if (typeof err?.message === 'string' && err.message.trim()) {
    return err.message.trim();
  }
  return 'Unknown authentication error';
}

/**
 * Resolves collaboration panel WebSocket state across boolean `isConnected`
 * and explicit `connectionStatus` ('connecting' | 'connected' | 'disconnected').
 */
export function resolvePanelConnectionState(isConnected, connectionStatus) {
  if (
    connectionStatus === 'connected' ||
    connectionStatus === 'connecting' ||
    connectionStatus === 'disconnected'
  ) {
    if (connectionStatus === 'connected' && isConnected === false) {
      return 'disconnected';
    }
    return connectionStatus;
  }
  return isConnected ? 'connected' : 'connecting';
}

/**
 * Resolves Back-to-Dashboard behavior when HTTP room leave fails after retries.
 * Never marks server-side leave as completed when `exitResult.left` is false.
 */
export function handleBackExitDecision({
  exitResult,
  confirmForceLeave,
  formatError = formatRoomError
}) {
  if (exitResult?.left) {
    return {
      shouldNavigate: true,
      serverLeft: true,
      forceNavigated: false,
      warningMessage: null
    };
  }

  const warningMessage = formatError(
    exitResult?.error,
    'Could not confirm leaving room on server. Persistent membership may still be active.'
  );
  const confirmed =
    typeof confirmForceLeave === 'function' ? Boolean(confirmForceLeave(warningMessage)) : false;

  return {
    shouldNavigate: confirmed,
    serverLeft: false,
    forceNavigated: confirmed,
    warningMessage
  };
}
