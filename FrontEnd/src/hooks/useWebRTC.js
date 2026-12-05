import { useState, useEffect, useRef, useCallback } from 'react';
import { toast } from 'react-toastify';
import { getIceServers } from '../config/webrtcConfig';
import { callService, SignalType } from '../services/callService';
import { websocketService } from '../services/websocketService';
import { normalizeRoomCode } from '../utils/roomCode';
import {
  buildDirectedSignalTarget,
  cleanupPeerState,
  evaluateOfferGlare,
  formatSafeErrorDetail,
  isDirectedSignalForUser,
  isPolitePeer,
  parseCallPresencePayload,
  resolveActiveLocalTracks,
  stopMediaStreamTracks
} from '../utils/webrtcSignal';
import { useLocalMedia } from './useLocalMedia';
import { useScreenShare } from './useScreenShare';

export const useWebRTC = ({ roomCode, currentUser, isRoomJoined = false, isWsConnected = true }) => {
  const canonicalRoomCode = normalizeRoomCode(roomCode);
  // Local media hook
  const {
    localStream,
    audioEnabled,
    videoEnabled,
    hasCamera,
    hasMicrophone,
    isStarting: isMediaStarting,
    mediaError,
    startLocalMedia,
    toggleAudio: toggleLocalAudio,
    toggleVideo: toggleLocalVideo,
    stopLocalMedia
  } = useLocalMedia();

  // Screen share hook
  const {
    screenStream,
    isScreenSharing,
    screenError,
    startScreenShare: startLocalScreenShare,
    stopScreenShare: stopLocalScreenShare
  } = useScreenShare();

  // Call status state
  const [isInCall, setIsInCall] = useState(false);
  const [isConnecting, setIsConnecting] = useState(false);
  const [connectionState, setConnectionState] = useState('disconnected'); // disconnected, connecting, connected, reconnecting
  const [remoteStreams, setRemoteStreams] = useState({}); // userId -> MediaStream
  const [remoteParticipants, setRemoteParticipants] = useState({}); // userId -> { userId, username, color, audioEnabled, videoEnabled, isScreenSharing }
  const [activeCallParticipants, setActiveCallParticipants] = useState([]); // Array from server presence
  const [incomingCallAlert, setIncomingCallAlert] = useState(null); // { startedBy, timestamp }
  const [activeSpeakerId, setActiveSpeakerId] = useState(null);

  // References to preserve instances across re-renders
  const peerConnectionsRef = useRef(new Map()); // userId -> RTCPeerConnection
  const remoteStreamsRef = useRef({}); // userId -> MediaStream
  const pendingCandidatesRef = useRef(new Map()); // userId -> RTCIceCandidate[]
  const makingOfferRef = useRef(new Map()); // userId -> boolean (prevents concurrent offer races)
  const ignoringOfferRef = useRef(new Map()); // userId -> boolean (impolite peer collision guard)
  const isInCallRef = useRef(false);
  const currentUserRef = useRef(currentUser);
  const canonicalRoomCodeRef = useRef(canonicalRoomCode);
  const isScreenSharingRef = useRef(isScreenSharing);
  const screenStreamRef = useRef(screenStream);
  const localStreamRef = useRef(localStream);
  const leaveCallRef = useRef(null);
  const wasWsConnectedRef = useRef(isWsConnected);

  useEffect(() => {
    isInCallRef.current = isInCall;
  }, [isInCall]);

  useEffect(() => {
    currentUserRef.current = currentUser;
  }, [currentUser]);

  canonicalRoomCodeRef.current = canonicalRoomCode;
  isScreenSharingRef.current = isScreenSharing;
  screenStreamRef.current = screenStream;
  localStreamRef.current = localStream;

  /**
   * Helper to normalize user ID as string for consistent dictionary keys
   */
  const getUserIdStr = (user) => {
    if (!user) return 'anonymous';
    return String(user.id || user.userId || user.sub || user.email || user.name || 'anonymous');
  };

  const myUserId = getUserIdStr(currentUser);
  const myUserIdRef = useRef(myUserId);
  myUserIdRef.current = myUserId;

  /**
   * Create or retrieve a peer connection for a given remote userId using always-latest stream refs
   */
  const getOrCreatePeerConnection = useCallback((peerUserId, _peerUsername) => {
    const peerIdStr = String(peerUserId);

    if (peerConnectionsRef.current.has(peerIdStr)) {
      const existingPc = peerConnectionsRef.current.get(peerIdStr);
      if (existingPc.signalingState !== 'closed') {
        return existingPc;
      }
      peerConnectionsRef.current.delete(peerIdStr);
    }

    const config = {
      iceServers: getIceServers(),
      iceCandidatePoolSize: 10
    };

    const pc = new RTCPeerConnection(config);
    peerConnectionsRef.current.set(peerIdStr, pc);

    // Prepare container for remote stream
    if (!remoteStreamsRef.current[peerIdStr]) {
      remoteStreamsRef.current[peerIdStr] = new MediaStream();
      setRemoteStreams({ ...remoteStreamsRef.current });
    }

    // Handle remote tracks added by peer
    pc.ontrack = (event) => {
      console.log(`[WebRTC] Received remote track from peer ${peerIdStr}:`, event.track.kind);
      const stream = remoteStreamsRef.current[peerIdStr] || new MediaStream();

      // Add track if not already in stream
      if (!stream.getTracks().some((t) => t.id === event.track.id)) {
        stream.addTrack(event.track);
      }
      remoteStreamsRef.current[peerIdStr] = stream;
      setRemoteStreams({ ...remoteStreamsRef.current });
    };

    // Handle ICE candidates generated locally to send to remote peer
    pc.onicecandidate = (event) => {
      const activeRoom = canonicalRoomCodeRef.current;
      const selfId = myUserIdRef.current;
      if (event.candidate && activeRoom) {
        websocketService.sendCallSignal(activeRoom, {
          type: SignalType.ICE_CANDIDATE,
          roomCode: activeRoom,
          senderId: selfId,
          senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
          ...buildDirectedSignalTarget(peerIdStr),
          candidate: JSON.stringify(event.candidate.toJSON())
        });
      }
    };

    // Connection state changes
    pc.onconnectionstatechange = () => {
      console.log(`[WebRTC] Peer ${peerIdStr} connectionState:`, pc.connectionState);
      if (pc.connectionState === 'connected') {
        setConnectionState('connected');
      } else if (pc.connectionState === 'disconnected' || pc.connectionState === 'failed') {
        setConnectionState('reconnecting');
      }
    };

    pc.oniceconnectionstatechange = () => {
      console.log(`[WebRTC] Peer ${peerIdStr} iceConnectionState:`, pc.iceConnectionState);
    };

    // Read latest local/screen tracks from mutable refs so synchronous joinCall never closes over stale null state
    const activeTracks = resolveActiveLocalTracks({
      screenStream: screenStreamRef.current,
      localStream: localStreamRef.current
    });
    activeTracks.forEach(({ track, stream }) => {
      try {
        pc.addTrack(track, stream);
      } catch (e) {
        console.warn(`[WebRTC] Could not add track to peer ${peerIdStr}:`, formatSafeErrorDetail(e));
      }
    });

    return pc;
  }, []);

  /**
   * Drain any queued ICE candidates once remote description is set
   */
  const drainCandidateQueue = useCallback(async (peerUserId, pc) => {
    const peerIdStr = String(peerUserId);
    const queue = pendingCandidatesRef.current.get(peerIdStr) || [];
    if (queue.length > 0) {
      console.log(`[WebRTC] Draining ${queue.length} queued ICE candidates for peer ${peerIdStr}`);
      for (const candidate of queue) {
        try {
          await pc.addIceCandidate(candidate);
        } catch (e) {
          console.warn(`[WebRTC] Error adding queued ICE candidate for ${peerIdStr}:`, formatSafeErrorDetail(e));
        }
      }
      pendingCandidatesRef.current.delete(peerIdStr);
    }
  }, []);

  /**
   * Send an SDP offer to a specific remote peer with concurrency & signaling-state glare guards
   */
  const initiateOfferToPeer = useCallback(async (peerUserId, peerUsername) => {
    const peerIdStr = String(peerUserId);
    const activeRoom = canonicalRoomCodeRef.current;
    const selfId = myUserIdRef.current;
    if (!activeRoom || makingOfferRef.current.get(peerIdStr)) {
      return;
    }

    console.log(`[WebRTC] Initiating offer to peer ${peerIdStr}`);
    makingOfferRef.current.set(peerIdStr, true);

    try {
      const pc = getOrCreatePeerConnection(peerIdStr, peerUsername);
      if (pc.signalingState !== 'stable') {
        return;
      }

      const offer = await pc.createOffer({
        offerToReceiveAudio: true,
        offerToReceiveVideo: true
      });
      if (pc.signalingState !== 'stable' || !isInCallRef.current) {
        return;
      }
      await pc.setLocalDescription(offer);

      websocketService.sendCallSignal(activeRoom, {
        type: SignalType.OFFER,
        roomCode: activeRoom,
        senderId: selfId,
        senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
        ...buildDirectedSignalTarget(peerIdStr),
        sdp: offer.sdp,
        audioEnabled,
        videoEnabled,
        isScreenSharing
      });
    } catch (err) {
      console.error(`[WebRTC] Failed to create offer for peer ${peerIdStr}:`, formatSafeErrorDetail(err));
    } finally {
      makingOfferRef.current.set(peerIdStr, false);
    }
  }, [getOrCreatePeerConnection, audioEnabled, videoEnabled, isScreenSharing]);

  /**
   * Handle incoming signaling messages from STOMP subscription
   */
  const handleSignalMessage = useCallback(async (msg) => {
    if (!msg || !msg.type) return;

    const senderIdStr = String(msg.senderId || '');

    // Ignore messages generated by ourselves
    if (senderIdStr === myUserId) {
      return;
    }

    // Strictly require matching target recipient on directed signaling (OFFER/ANSWER/ICE_CANDIDATE)
    if (!isDirectedSignalForUser(msg, myUserId)) {
      return;
    }

    console.log(`[WebRTC] Received signal ${msg.type} from ${senderIdStr}`);

    switch (msg.type) {
      case SignalType.CALL_STARTED: {
        if (!isInCallRef.current) {
          setIncomingCallAlert({
            startedBy: msg.senderName || 'A teammate',
            timestamp: Date.now()
          });
        }
        break;
      }

      case SignalType.CALL_ENDED: {
        setIncomingCallAlert(null);
        break;
      }

      case SignalType.CALL_PRESENCE: {
        if (msg.payload != null) {
          try {
            const list = parseCallPresencePayload(msg.payload);
            setActiveCallParticipants(list);

            // Sync remote participants state
            const updated = {};
            list.forEach((p) => {
              const pId = String(p.userId);
              if (pId !== myUserId) {
                updated[pId] = p;
              }
            });
            setRemoteParticipants(updated);
          } catch (e) {
            console.warn('[WebRTC] Failed to handle CALL_PRESENCE payload:', formatSafeErrorDetail(e));
          }
        }
        break;
      }

      case SignalType.USER_JOINED:
      case SignalType.JOIN_CALL: {
        // A new user joined the call. If we are already in the call, we initiate an offer to them.
        if (isInCallRef.current) {
          console.log(`[WebRTC] Participant joined call: ${senderIdStr}. Preparing offer...`);
          setRemoteParticipants((prev) => ({
            ...prev,
            [senderIdStr]: {
              userId: senderIdStr,
              username: msg.senderName || 'Participant',
              audioEnabled: msg.audioEnabled !== false,
              videoEnabled: msg.videoEnabled !== false,
              isScreenSharing: !!msg.isScreenSharing
            }
          }));

          // Deterministic initiator: existing participants initiate offer to the joining user
          await initiateOfferToPeer(senderIdStr, msg.senderName);
        }
        break;
      }

      case SignalType.OFFER: {
        if (!isInCallRef.current) {
          console.log('[WebRTC] Received offer while not in call. Ignoring.');
          return;
        }

        try {
          console.log(`[WebRTC] Handling offer from ${senderIdStr}`);
          const pc = getOrCreatePeerConnection(senderIdStr, msg.senderName);
          const polite = isPolitePeer(myUserIdRef.current, senderIdStr);
          const { ignoreOffer, needsRollback } = evaluateOfferGlare({
            isPolite: polite,
            makingOffer: makingOfferRef.current.get(senderIdStr),
            signalingState: pc.signalingState
          });

          ignoringOfferRef.current.set(senderIdStr, ignoreOffer);
          if (ignoreOffer) {
            console.log(`[WebRTC] Ignoring colliding offer from ${senderIdStr} as impolite peer`);
            return;
          }

          if (needsRollback && typeof pc.setLocalDescription === 'function') {
            await pc.setLocalDescription({ type: 'rollback' });
          }

          await pc.setRemoteDescription(new RTCSessionDescription({
            type: 'offer',
            sdp: msg.sdp
          }));

          // Drain queued candidates for this peer
          await drainCandidateQueue(senderIdStr, pc);

          // Create answer
          const answer = await pc.createAnswer();
          await pc.setLocalDescription(answer);

          // Send answer back to sender
          websocketService.sendCallSignal(canonicalRoomCode, {
            type: SignalType.ANSWER,
            roomCode: canonicalRoomCode,
            senderId: myUserIdRef.current,
            senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
            ...buildDirectedSignalTarget(senderIdStr),
            sdp: answer.sdp,
            audioEnabled,
            videoEnabled,
            isScreenSharing
          });

          // Update sender state
          setRemoteParticipants((prev) => ({
            ...prev,
            [senderIdStr]: {
              ...(prev[senderIdStr] || {}),
              userId: senderIdStr,
              username: msg.senderName || prev[senderIdStr]?.username || 'Participant',
              audioEnabled: msg.audioEnabled !== false,
              videoEnabled: msg.videoEnabled !== false,
              isScreenSharing: !!msg.isScreenSharing
            }
          }));
        } catch (err) {
          console.error(`[WebRTC] Error handling offer from ${senderIdStr}:`, formatSafeErrorDetail(err));
        }
        break;
      }

      case SignalType.ANSWER: {
        if (!isInCallRef.current) return;

        try {
          console.log(`[WebRTC] Handling answer from ${senderIdStr}`);
          const pc = peerConnectionsRef.current.get(senderIdStr);
          if (pc && pc.signalingState === 'have-local-offer') {
            await pc.setRemoteDescription(new RTCSessionDescription({
              type: 'answer',
              sdp: msg.sdp
            }));
            await drainCandidateQueue(senderIdStr, pc);
          }
        } catch (err) {
          console.error(`[WebRTC] Error handling answer from ${senderIdStr}:`, formatSafeErrorDetail(err));
        }
        break;
      }

      case SignalType.ICE_CANDIDATE: {
        if (!isInCallRef.current || !msg.candidate) return;

        try {
          const candidateData = JSON.parse(msg.candidate);
          const iceCandidate = new RTCIceCandidate(candidateData);
          const pc = peerConnectionsRef.current.get(senderIdStr);

          if (pc && pc.remoteDescription && pc.remoteDescription.type) {
            await pc.addIceCandidate(iceCandidate);
          } else {
            // Queue candidate until remote description is set
            const queue = pendingCandidatesRef.current.get(senderIdStr) || [];
            queue.push(iceCandidate);
            pendingCandidatesRef.current.set(senderIdStr, queue);
          }
        } catch (err) {
          if (!ignoringOfferRef.current.get(senderIdStr)) {
            console.warn(`[WebRTC] Error processing ICE candidate from ${senderIdStr}:`, formatSafeErrorDetail(err));
          }
        }
        break;
      }

      case SignalType.MEDIA_STATE_CHANGED: {
        setRemoteParticipants((prev) => {
          const current = prev[senderIdStr] || { userId: senderIdStr, username: msg.senderName || 'Participant' };
          return {
            ...prev,
            [senderIdStr]: {
              ...current,
              audioEnabled: msg.audioEnabled !== undefined ? msg.audioEnabled : current.audioEnabled,
              videoEnabled: msg.videoEnabled !== undefined ? msg.videoEnabled : current.videoEnabled,
              isScreenSharing: msg.isScreenSharing !== undefined ? msg.isScreenSharing : current.isScreenSharing
            }
          };
        });
        break;
      }

      case SignalType.USER_LEFT:
      case SignalType.LEAVE_CALL: {
        console.log(`[WebRTC] Participant left call: ${senderIdStr}`);
        cleanupPeerState({
          peerId: senderIdStr,
          peerConnections: peerConnectionsRef.current,
          pendingCandidates: pendingCandidatesRef.current,
          remoteStreams: remoteStreamsRef.current,
          makingOffers: makingOfferRef.current,
          ignoringOffers: ignoringOfferRef.current
        });
        setRemoteStreams({ ...remoteStreamsRef.current });

        setRemoteParticipants((prev) => {
          const updated = { ...prev };
          delete updated[senderIdStr];
          return updated;
        });
        break;
      }

      default:
        break;
    }
  }, [myUserId, canonicalRoomCode, getOrCreatePeerConnection, drainCandidateQueue, initiateOfferToPeer, audioEnabled, videoEnabled, isScreenSharing]);

  /**
   * Register STOMP signaling callback
   */
  useEffect(() => {
    websocketService.setCallSignalCallback(handleSignalMessage);
    return () => {
      websocketService.setCallSignalCallback(null);
    };
  }, [handleSignalMessage]);

  /**
   * Fetch active call participants only after HTTP room membership is established
   */
  useEffect(() => {
    if (!canonicalRoomCode || !isRoomJoined) {
      setActiveCallParticipants([]);
      setIncomingCallAlert(null);
      return;
    }

    let cancelled = false;
    callService.getCallParticipants(canonicalRoomCode)
      .then((data) => {
        if (cancelled) return;
        if (Array.isArray(data) && data.length > 0) {
          setActiveCallParticipants(data);
          if (!isInCallRef.current) {
            setIncomingCallAlert({
              startedBy: data[0].username || 'A collaborator',
              timestamp: Date.now()
            });
          }
        }
      })
      .catch((e) => console.warn('Could not load call participants:', formatSafeErrorDetail(e)));

    return () => {
      cancelled = true;
    };
  }, [canonicalRoomCode, isRoomJoined]);

  /**
   * Action: Join active or start a new call
   */
  const joinCall = useCallback(async () => {
    if (!canonicalRoomCode || !isRoomJoined) {
      toast.error('Join the collaboration room before joining a call');
      return false;
    }
    setIsConnecting(true);
    setConnectionState('connecting');
    setIncomingCallAlert(null);
    let acquiredStream = null;

    try {
      // 1. Acquire local camera / microphone stream
      const stream = await startLocalMedia({ video: true, audio: true });
      if (!stream) {
        setIsConnecting(false);
        setConnectionState('disconnected');
        return false;
      }
      acquiredStream = stream;
      localStreamRef.current = stream;

      setIsInCall(true);
      isInCallRef.current = true;

      // 2. Fetch existing participants already in this room's call
      let existingList = [];
      try {
        existingList = await callService.getCallParticipants(canonicalRoomCode);
      } catch (err) {
        console.warn('Could not fetch existing call participants:', formatSafeErrorDetail(err));
      }

      // 3. Send JOIN_CALL signal via STOMP
      websocketService.sendCallJoin(canonicalRoomCode, {
        audioEnabled: true,
        videoEnabled: true,
        isScreenSharing: false
      });

      // 4. For any existing call participant, initiate an offer
      if (Array.isArray(existingList)) {
        for (const peer of existingList) {
          const peerId = String(peer.userId);
          if (peerId !== myUserId) {
            await initiateOfferToPeer(peerId, peer.username);
          }
        }
      }

      setIsConnecting(false);
      setConnectionState('connected');
      toast.success('Joined collaboration call');
      return true;
    } catch (err) {
      console.error('[WebRTC] Error joining call:', formatSafeErrorDetail(err));
      if (acquiredStream) {
        stopMediaStreamTracks(acquiredStream);
      }
      stopLocalMedia();
      peerConnectionsRef.current.forEach((pc) => {
        try {
          pc.close();
        } catch {
          // Ignore close error
        }
      });
      peerConnectionsRef.current.clear();
      pendingCandidatesRef.current.clear();
      makingOfferRef.current.clear();
      ignoringOfferRef.current.clear();
      localStreamRef.current = null;
      remoteStreamsRef.current = {};
      setRemoteStreams({});
      setRemoteParticipants({});
      setIsConnecting(false);
      setIsInCall(false);
      isInCallRef.current = false;
      setConnectionState('disconnected');
      toast.error('Failed to join call');
      return false;
    }
  }, [startLocalMedia, stopLocalMedia, canonicalRoomCode, isRoomJoined, myUserId, initiateOfferToPeer]);

  /**
   * Action: Leave call, close peer connections, stop all hardware tracks
   */
  const leaveCall = useCallback((options = {}) => {
    const { skipSignal = false, silent = false } = options || {};
    if (!isInCallRef.current) return;
    isInCallRef.current = false;

    const activeRoom = canonicalRoomCodeRef.current;

    // 1. Notify server & room participants while membership/STOMP are active
    if (!skipSignal && activeRoom) {
      websocketService.sendCallLeave(activeRoom);
    }

    // 2. Stop screen share if currently sharing
    if (isScreenSharingRef.current) {
      stopLocalScreenShare(peerConnectionsRef.current, () => localStreamRef.current);
    }

    // 3. Stop local camera/mic stream
    stopLocalMedia();

    // 4. Close all peer connections and clear pending ICE candidates & signaling flags
    peerConnectionsRef.current.forEach((pc) => {
      try {
        pc.close();
      } catch (e) {
        // Ignore close error
      }
    });
    peerConnectionsRef.current.clear();
    pendingCandidatesRef.current.clear();
    makingOfferRef.current.clear();
    ignoringOfferRef.current.clear();
    localStreamRef.current = null;
    screenStreamRef.current = null;
    Object.values(remoteStreamsRef.current).forEach((stream) => stopMediaStreamTracks(stream));
    remoteStreamsRef.current = {};

    setRemoteStreams({});
    setRemoteParticipants({});
    setIsInCall(false);
    setIsConnecting(false);
    setConnectionState('disconnected');

    if (!silent) {
      toast.info('Left call');
    }
  }, [stopLocalScreenShare, stopLocalMedia]);

  leaveCallRef.current = leaveCall;

  // Reset local call state consistently if STOMP disconnects unexpectedly mid-call
  useEffect(() => {
    const wasConnected = wasWsConnectedRef.current;
    wasWsConnectedRef.current = isWsConnected;

    if (wasConnected && !isWsConnected && isInCallRef.current) {
      leaveCallRef.current?.({ skipSignal: true, silent: true });
      toast.warn('Call ended because collaboration connection was lost.');
    }
  }, [isWsConnected]);

  /**
   * Toggle local microphone with signal notification
   */
  const toggleAudio = useCallback(() => {
    const newState = toggleLocalAudio();
    if (canonicalRoomCode) {
      websocketService.sendCallSignal(canonicalRoomCode, {
        type: SignalType.MEDIA_STATE_CHANGED,
        roomCode: canonicalRoomCode,
        senderId: myUserId,
        senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
        audioEnabled: newState,
        videoEnabled,
        isScreenSharing
      });
    }
    return newState;
  }, [toggleLocalAudio, canonicalRoomCode, myUserId, videoEnabled, isScreenSharing]);

  /**
   * Toggle local camera with signal notification
   */
  const toggleVideo = useCallback(() => {
    const newState = toggleLocalVideo();
    if (canonicalRoomCode) {
      websocketService.sendCallSignal(canonicalRoomCode, {
        type: SignalType.MEDIA_STATE_CHANGED,
        roomCode: canonicalRoomCode,
        senderId: myUserId,
        senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
        audioEnabled,
        videoEnabled: newState,
        isScreenSharing
      });
    }
    return newState;
  }, [toggleLocalVideo, canonicalRoomCode, myUserId, audioEnabled, isScreenSharing]);

  /**
   * Toggle screen sharing with peer track replacement and signal notification
   */
  const toggleScreenShare = useCallback(async () => {
    if (!canonicalRoomCode) return;
    const getLatestLocalStream = () => localStreamRef.current;

    if (isScreenSharing) {
      await stopLocalScreenShare(peerConnectionsRef.current, getLatestLocalStream);
      websocketService.sendCallSignal(canonicalRoomCode, {
        type: SignalType.MEDIA_STATE_CHANGED,
        roomCode: canonicalRoomCode,
        senderId: myUserId,
        senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
        audioEnabled,
        videoEnabled,
        isScreenSharing: false
      });
    } else {
      const stream = await startLocalScreenShare(peerConnectionsRef.current, getLatestLocalStream, () => {
        // Callback triggered when browser's native "Stop sharing" button is clicked
        websocketService.sendCallSignal(canonicalRoomCode, {
          type: SignalType.MEDIA_STATE_CHANGED,
          roomCode: canonicalRoomCode,
          senderId: myUserId,
          senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
          audioEnabled,
          videoEnabled,
          isScreenSharing: false
        });
      });

      if (stream) {
        websocketService.sendCallSignal(canonicalRoomCode, {
          type: SignalType.MEDIA_STATE_CHANGED,
          roomCode: canonicalRoomCode,
          senderId: myUserId,
          senderName: currentUserRef.current?.name || currentUserRef.current?.email || 'User',
          audioEnabled,
          videoEnabled,
          isScreenSharing: true
        });
      }
    }
  }, [isScreenSharing, stopLocalScreenShare, startLocalScreenShare, canonicalRoomCode, myUserId, audioEnabled, videoEnabled]);

  // Clean up only on actual component unmount
  useEffect(() => {
    return () => {
      if (isInCallRef.current) {
        leaveCallRef.current?.({ silent: true });
      }
    };
  }, []);

  return {
    // Media streams
    localStream,
    screenStream,
    remoteStreams,
    // Status
    isInCall,
    isConnecting,
    connectionState,
    audioEnabled,
    videoEnabled,
    isScreenSharing,
    hasCamera,
    hasMicrophone,
    mediaError,
    screenError,
    // Participants
    remoteParticipants,
    activeCallParticipants,
    activeCallCount: activeCallParticipants.length,
    incomingCallAlert,
    setIncomingCallAlert,
    activeSpeakerId,
    // Actions
    joinCall,
    leaveCall,
    toggleAudio,
    toggleVideo,
    toggleScreenShare
  };
};
