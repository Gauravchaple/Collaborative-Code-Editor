import { useState, useCallback, useRef, useEffect } from 'react';
import { toast } from 'react-toastify';
import {
  formatSafeErrorDetail,
  restoreCameraTrackOnPeers,
  stopMediaStreamTracks
} from '../utils/webrtcSignal';

export const useScreenShare = () => {
  const [screenStream, setScreenStream] = useState(null);
  const [isScreenSharing, setIsScreenSharing] = useState(false);
  const [screenError, setScreenError] = useState(null);

  const screenStreamRef = useRef(null);
  const latestLocalStreamSourceRef = useRef(null);
  const latestPeerConnectionsRef = useRef(null);
  const stoppingRef = useRef(false);

  const cleanupDisplayStream = useCallback(() => {
    if (screenStreamRef.current) {
      stopMediaStreamTracks(screenStreamRef.current);
      screenStreamRef.current = null;
    }
  }, []);

  /**
   * Stop screen sharing and restore the latest camera video track across all peer connections.
   */
  const stopScreenShare = useCallback(async (peerConnectionsMap, localStreamSource) => {
    if (stoppingRef.current && !screenStreamRef.current) {
      return;
    }
    stoppingRef.current = true;
    try {
      cleanupDisplayStream();
      setScreenStream(null);
      setIsScreenSharing(false);

      const targetPeers = peerConnectionsMap || latestPeerConnectionsRef.current || new Map();
      const targetLocalStream = localStreamSource !== undefined
        ? localStreamSource
        : latestLocalStreamSourceRef.current;

      await restoreCameraTrackOnPeers(targetPeers, targetLocalStream);
    } finally {
      stoppingRef.current = false;
    }
  }, [cleanupDisplayStream]);

  /**
   * Start screen sharing via getDisplayMedia and replace video track across all connected peer connections.
   */
  const startScreenShare = useCallback(async (peerConnectionsMap = new Map(), localStreamSource = null, onEndedCallback = null) => {
    latestPeerConnectionsRef.current = peerConnectionsMap;
    latestLocalStreamSourceRef.current = localStreamSource;

    if (!navigator.mediaDevices?.getDisplayMedia) {
      const msg = 'Screen sharing is not supported in this browser.';
      toast.error(msg);
      setScreenError(msg);
      return null;
    }

    try {
      setScreenError(null);
      cleanupDisplayStream();

      const displayStream = await navigator.mediaDevices.getDisplayMedia({
        video: {
          cursor: 'always',
          displaySurface: 'monitor'
        },
        audio: false // audio remains on microphone
      });

      const screenTrack = displayStream.getVideoTracks()[0];
      if (!screenTrack) {
        stopMediaStreamTracks(displayStream);
        throw new Error('No video track found in screen capture stream');
      }

      screenStreamRef.current = displayStream;
      setScreenStream(displayStream);
      setIsScreenSharing(true);

      // Replace camera video track with screen track across EVERY connected peer connection
      const replacePromises = [];
      peerConnectionsMap.forEach((pc) => {
        try {
          const senders = pc.getSenders ? pc.getSenders() : [];
          const videoSender = senders.find((s) => s.track && s.track.kind === 'video');
          if (videoSender) {
            replacePromises.push(videoSender.replaceTrack(screenTrack));
          } else if (pc.signalingState !== 'closed') {
            pc.addTrack(screenTrack, displayStream);
          }
        } catch (e) {
          console.warn('Could not replace track on peer connection:', formatSafeErrorDetail(e));
        }
      });
      await Promise.allSettled(replacePromises);

      // Handle user clicking browser's native "Stop sharing" button using always-latest stream ref/getter
      screenTrack.onended = () => {
        stopScreenShare(
          latestPeerConnectionsRef.current || peerConnectionsMap,
          latestLocalStreamSourceRef.current
        );
        onEndedCallback?.();
      };

      toast.info('Screen sharing started');
      return displayStream;
    } catch (err) {
      if (err.name === 'NotAllowedError') {
        console.log('Screen sharing canceled by user');
      } else {
        console.error('Failed to start screen sharing:', formatSafeErrorDetail(err));
        const msg = err.message || 'Could not start screen sharing';
        setScreenError(msg);
        toast.error(msg);
      }
      return null;
    }
  }, [cleanupDisplayStream, stopScreenShare]);

  // Cleanup on unmount
  useEffect(() => {
    return () => {
      cleanupDisplayStream();
    };
  }, [cleanupDisplayStream]);

  return {
    screenStream,
    isScreenSharing,
    screenError,
    startScreenShare,
    stopScreenShare
  };
};
