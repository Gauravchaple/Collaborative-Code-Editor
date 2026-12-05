/**
 * Parses CALL_PRESENCE payloads safely.
 * Backend CollaborationSessionService emits payload as a JSON array, while tests or legacy callers
 * may occasionally provide a JSON-encoded string.
 */
export function parseCallPresencePayload(payload) {
  if (payload == null) {
    return [];
  }
  if (Array.isArray(payload)) {
    return payload;
  }
  if (typeof payload === 'string') {
    const trimmed = payload.trim();
    if (!trimmed) {
      return [];
    }
    const parsed = JSON.parse(trimmed);
    return Array.isArray(parsed) ? parsed : [];
  }
  return [];
}

const DIRECTED_SIGNAL_TYPES = new Set(['OFFER', 'ANSWER', 'ICE_CANDIDATE']);

/**
 * Resolves the target participant ID from either canonical targetId or legacy receiverId.
 */
export function resolveSignalTargetId(msg) {
  if (!msg || typeof msg !== 'object') {
    return null;
  }
  const raw = msg.targetId ?? msg.receiverId;
  return raw != null && String(raw).trim() !== '' ? String(raw) : null;
}

/**
 * Enforces strict target matching for directed WebRTC signaling types (OFFER/ANSWER/ICE_CANDIDATE).
 */
export function isDirectedSignalForUser(msg, myUserId) {
  if (!msg || !msg.type || !DIRECTED_SIGNAL_TYPES.has(msg.type)) {
    return true;
  }
  const targetIdStr = resolveSignalTargetId(msg);
  return Boolean(targetIdStr && myUserId && targetIdStr === String(myUserId));
}

/**
 * Formats an error safely for client logging without emitting raw Error/Axios objects,
 * headers, tokens, or stack objects.
 */
export function formatSafeErrorDetail(err, fallback = 'Unexpected error') {
  if (!err) {
    return fallback;
  }
  const status = err?.response?.status;
  if (status) {
    return `HTTP ${status}`;
  }
  const name = typeof err?.name === 'string' && err.name.trim() ? err.name.trim() : '';
  const rawMessage = typeof err?.message === 'string' ? err.message.trim() : '';
  const sanitizedMsg = rawMessage.replace(/(Bearer\s+)[^\s\r\n]+/gi, '$1[REDACTED]');
  if (name && sanitizedMsg) {
    return `${name}: ${sanitizedMsg}`;
  }
  return sanitizedMsg || name || fallback;
}

/**
 * Builds consistent targetId and receiverId fields for directed WebRTC signaling payloads.
 */
export function buildDirectedSignalTarget(peerId) {
  if (peerId == null || String(peerId).trim() === '') {
    return {};
  }
  const numericId = Number(peerId);
  if (Number.isFinite(numericId) && Number.isInteger(numericId) && numericId > 0) {
    return {
      targetId: numericId,
      receiverId: numericId
    };
  }
  return {
    receiverId: String(peerId)
  };
}

/**
 * Stops all tracks on a MediaStream and clears any onended listeners safely.
 */
export function stopMediaStreamTracks(stream) {
  if (!stream || typeof stream.getTracks !== 'function') {
    return;
  }
  stream.getTracks().forEach((track) => {
    try {
      if (track && 'onended' in track) {
        track.onended = null;
      }
      track?.stop?.();
    } catch {
      // Ignore track stop errors during cleanup
    }
  });
}

/**
 * Resolves the latest video track from a MediaStream or stream-getter function.
 */
export function resolveCameraVideoTrack(localStreamSource) {
  const stream = typeof localStreamSource === 'function'
    ? localStreamSource()
    : localStreamSource;
  if (!stream || typeof stream.getVideoTracks !== 'function') {
    return null;
  }
  const track = stream.getVideoTracks()[0] || null;
  if (track && track.readyState === 'ended') {
    return null;
  }
  return track;
}

/**
 * Restores the latest camera video track (or null) across all RTCPeerConnection senders.
 */
export async function restoreCameraTrackOnPeers(peerConnectionsMap, localStreamSource) {
  const cameraTrack = resolveCameraVideoTrack(localStreamSource);
  if (!peerConnectionsMap || typeof peerConnectionsMap.forEach !== 'function') {
    return;
  }

  const restorePromises = [];
  peerConnectionsMap.forEach((pc) => {
    try {
      const senders = pc?.getSenders ? pc.getSenders() : [];
      const videoSender = senders.find(
        (s) => s && ((s.track && s.track.kind === 'video') || !s.track)
      );
      if (videoSender && typeof videoSender.replaceTrack === 'function') {
        restorePromises.push(videoSender.replaceTrack(cameraTrack));
      }
    } catch {
      // Ignore peer sender restoration errors
    }
  });
  await Promise.allSettled(restorePromises);
}

/**
 * Deterministic polite-peer tie breaker for simultaneous WebRTC offers (glare).
 * Lower canonical user ID yields (polite) and rolls back; higher ID keeps its offer (impolite).
 */
export function isPolitePeer(myUserId, peerUserId) {
  const selfStr = String(myUserId ?? '').trim();
  const peerStr = String(peerUserId ?? '').trim();
  if (!selfStr || !peerStr || selfStr === peerStr) {
    return false;
  }
  return selfStr < peerStr;
}

/**
 * Evaluates incoming SDP OFFER collision against local signaling state.
 */
export function evaluateOfferGlare({ isPolite, makingOffer, signalingState }) {
  const offerCollision = Boolean(makingOffer) || (Boolean(signalingState) && signalingState !== 'stable');
  const ignoreOffer = !isPolite && offerCollision;
  const needsRollback = Boolean(isPolite && offerCollision && signalingState && signalingState !== 'stable');
  return { offerCollision, ignoreOffer, needsRollback };
}

/**
 * Resolves live outbound media tracks (screen video takes precedence for video while preserving local audio).
 */
export function resolveActiveLocalTracks({ screenStream, localStream }) {
  const activeTracks = [];
  if (localStream && typeof localStream.getTracks === 'function') {
    localStream.getTracks().forEach((track) => {
      if (track?.readyState !== 'ended') {
        activeTracks.push({ track, stream: localStream });
      }
    });
  }
  if (screenStream && typeof screenStream.getVideoTracks === 'function') {
    const screenVideo = screenStream.getVideoTracks().find((t) => t?.readyState !== 'ended');
    if (screenVideo) {
      const idx = activeTracks.findIndex((item) => item.track?.kind === 'video');
      if (idx >= 0) {
        activeTracks[idx] = { track: screenVideo, stream: screenStream };
      } else {
        activeTracks.push({ track: screenVideo, stream: screenStream });
      }
    }
  }
  return activeTracks;
}

/**
 * Cleans up peer connection, pending ICE candidates, in-flight offer flags, and remote stream tracks for one peer.
 */
export function cleanupPeerState({
  peerId,
  peerConnections,
  pendingCandidates,
  remoteStreams,
  makingOffers,
  ignoringOffers
}) {
  const peerKey = String(peerId);
  const pc = peerConnections?.get?.(peerKey);
  if (pc) {
    try {
      pc.close?.();
    } catch {
      // Ignore close error
    }
    peerConnections.delete(peerKey);
  }
  pendingCandidates?.delete?.(peerKey);
  makingOffers?.delete?.(peerKey);
  ignoringOffers?.delete?.(peerKey);

  if (remoteStreams && peerKey in remoteStreams) {
    stopMediaStreamTracks(remoteStreams[peerKey]);
    delete remoteStreams[peerKey];
  }
}
