import { useState, useCallback, useRef, useEffect } from 'react';
import { toast } from 'react-toastify';
import { formatSafeErrorDetail } from '../utils/webrtcSignal';

export const useLocalMedia = () => {
  const [localStream, setLocalStream] = useState(null);
  const [audioEnabled, setAudioEnabled] = useState(true);
  const [videoEnabled, setVideoEnabled] = useState(true);
  const [hasCamera, setHasCamera] = useState(true);
  const [hasMicrophone, setHasMicrophone] = useState(true);
  const [isStarting, setIsStarting] = useState(false);
  const [mediaError, setMediaError] = useState(null);

  const streamRef = useRef(null);

  /**
   * Request media devices and acquire local MediaStream.
   * If video fails or is unavailable, gracefully fall back to audio-only.
   */
  const startLocalMedia = useCallback(async (options = { video: true, audio: true }) => {
    setIsStarting(true);
    setMediaError(null);

    // Stop any existing stream before starting a new one
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((t) => t.stop());
      streamRef.current = null;
    }

    try {
      let stream = null;

      // Check device availability if supported
      if (navigator.mediaDevices?.enumerateDevices) {
        try {
          const devices = await navigator.mediaDevices.enumerateDevices();
          const videoInputs = devices.filter((d) => d.kind === 'videoinput');
          const audioInputs = devices.filter((d) => d.kind === 'audioinput');

          setHasCamera(videoInputs.length > 0);
          setHasMicrophone(audioInputs.length > 0);

          if (videoInputs.length === 0) {
            options.video = false;
          }
          if (audioInputs.length === 0) {
            options.audio = false;
          }
        } catch (e) {
          console.warn('Could not enumerate media devices:', formatSafeErrorDetail(e));
        }
      }

      // First attempt: Request user's requested media constraints
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: options.video
            ? {
                width: { ideal: 1280 },
                height: { ideal: 720 },
                facingMode: 'user'
              }
            : false,
          audio: options.audio
            ? {
                echoCancellation: true,
                noiseSuppression: true,
                autoGainControl: true
              }
            : false
        });
      } catch (primaryErr) {
        // Fallback: If camera is busy or unavailable, attempt audio-only
        if (
          options.video &&
          (primaryErr.name === 'NotFoundError' ||
            primaryErr.name === 'DevicesNotFoundError' ||
            primaryErr.name === 'NotReadableError' ||
            primaryErr.name === 'OverconstrainedError')
        ) {
          console.warn('Video acquisition failed, falling back to audio-only:', formatSafeErrorDetail(primaryErr));
          setHasCamera(false);
          stream = await navigator.mediaDevices.getUserMedia({
            video: false,
            audio: true
          });
          toast.info('Camera unavailable. Joined as audio-only.');
        } else {
          throw primaryErr;
        }
      }

      streamRef.current = stream;
      setLocalStream(stream);

      // Initialize track enabled states
      const audioTrack = stream.getAudioTracks()[0];
      const videoTrack = stream.getVideoTracks()[0];

      setAudioEnabled(audioTrack ? audioTrack.enabled : false);
      setVideoEnabled(videoTrack ? videoTrack.enabled : false);

      return stream;
    } catch (err) {
      console.error('Failed to obtain local media stream:', formatSafeErrorDetail(err));
      let message = 'Could not access camera/microphone.';

      if (err.name === 'NotAllowedError' || err.name === 'PermissionDeniedError') {
        message = 'Camera/Microphone permission denied. Please allow access in browser settings.';
      } else if (err.name === 'NotFoundError' || err.name === 'DevicesNotFoundError') {
        message = 'No camera or microphone found on your device.';
      } else if (err.name === 'NotReadableError') {
        message = 'Camera or microphone is currently in use by another application.';
      }

      setMediaError(message);
      toast.error(message);
      return null;
    } finally {
      setIsStarting(false);
    }
  }, []);

  /**
   * Toggle microphone mute / unmute
   */
  const toggleAudio = useCallback((forceState) => {
    if (!streamRef.current) return false;

    const audioTracks = streamRef.current.getAudioTracks();
    if (audioTracks.length === 0) return false;

    const newState = forceState !== undefined ? forceState : !audioTracks[0].enabled;
    audioTracks.forEach((track) => {
      track.enabled = newState;
    });

    setAudioEnabled(newState);
    return newState;
  }, []);

  /**
   * Toggle camera video on / off
   */
  const toggleVideo = useCallback((forceState) => {
    if (!streamRef.current) return false;

    const videoTracks = streamRef.current.getVideoTracks();
    if (videoTracks.length === 0) return false;

    const newState = forceState !== undefined ? forceState : !videoTracks[0].enabled;
    videoTracks.forEach((track) => {
      track.enabled = newState;
    });

    setVideoEnabled(newState);
    return newState;
  }, []);

  /**
   * Stop all tracks and release camera/microphone hardware immediately
   */
  const stopLocalMedia = useCallback(() => {
    if (streamRef.current) {
      streamRef.current.getTracks().forEach((track) => {
        try {
          track.stop();
        } catch (e) {
          // Ignore track stop error
        }
      });
      streamRef.current = null;
    }
    setLocalStream(null);
  }, []);

  // Ensure hardware tracks are stopped when hook unmounts
  useEffect(() => {
    return () => {
      if (streamRef.current) {
        streamRef.current.getTracks().forEach((t) => t.stop());
        streamRef.current = null;
      }
    };
  }, []);

  return {
    localStream,
    audioEnabled,
    videoEnabled,
    hasCamera,
    hasMicrophone,
    isStarting,
    mediaError,
    startLocalMedia,
    toggleAudio,
    toggleVideo,
    stopLocalMedia
  };
};
