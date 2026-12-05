import React, { useRef, useEffect } from 'react';
import { MicOff, Monitor, VideoOff } from 'lucide-react';

export const VideoTile = ({
  stream,
  username = 'User',
  isLocal = false,
  isMuted = false,
  isVideoOff = false,
  isScreenSharing = false,
  isSpeaking = false,
  color = '#8B5CF6'
}) => {
  const videoRef = useRef(null);

  useEffect(() => {
    if (videoRef.current && stream) {
      videoRef.current.srcObject = stream;
      videoRef.current.play().catch((err) => {
        console.warn('Autoplay prevented or stream interrupted:', err);
      });
    }
  }, [stream]);

  const hasVideoTrack = stream && stream.getVideoTracks().some((t) => t.enabled && t.readyState === 'live');
  const showVideo = !isVideoOff && hasVideoTrack;

  return (
    <div
      className="position-relative rounded-3 overflow-hidden d-flex align-items-center justify-content-center shadow-sm"
      style={{
        backgroundColor: '#171025',
        border: isSpeaking ? '2px solid #8B5CF6' : '1px solid #38294D',
        boxShadow: isSpeaking ? '0 0 12px rgba(139, 92, 246, 0.45)' : 'none',
        aspectRatio: '16/9',
        minHeight: '130px',
        width: '100%',
        transition: 'all 0.2s ease'
      }}
    >
      {/* Video Element */}
      <video
        ref={videoRef}
        autoPlay
        playsInline
        muted={isLocal} // Always mute local video to prevent echo feedback
        className="w-100 h-100"
        style={{
          objectFit: isScreenSharing ? 'contain' : 'cover',
          display: showVideo ? 'block' : 'none',
          transform: isLocal && !isScreenSharing ? 'scaleX(-1)' : 'none' // Mirror local camera preview
        }}
      />

      {/* Fallback Avatar when camera is turned off */}
      {!showVideo && (
        <div className="d-flex flex-column align-items-center justify-content-center gap-2 p-3 text-center">
          <div
            className="rounded-circle d-flex align-items-center justify-content-center shadow"
            style={{
              width: 52,
              height: 52,
              backgroundColor: color || '#8B5CF6',
              color: '#0B0714',
              fontWeight: 700,
              fontSize: '1.3rem'
            }}
          >
            {username ? username[0].toUpperCase() : 'U'}
          </div>
          <div className="d-flex align-items-center gap-1 text-muted small" style={{ fontSize: '0.75rem' }}>
            <VideoOff size={12} />
            <span>Camera Off</span>
          </div>
        </div>
      )}

      {/* Screen Sharing badge */}
      {isScreenSharing && (
        <div
          className="position-absolute top-0 start-0 m-2 px-2 py-0.5 rounded-pill d-flex align-items-center gap-1 shadow-sm"
          style={{
            backgroundColor: 'rgba(139, 92, 246, 0.85)',
            backdropFilter: 'blur(4px)',
            color: '#FFF',
            fontSize: '0.68rem',
            fontWeight: 600
          }}
        >
          <Monitor size={11} />
          <span>Screen</span>
        </div>
      )}

      {/* Name and Mute indicator bar */}
      <div
        className="position-absolute bottom-0 start-0 end-0 p-2 d-flex align-items-center justify-content-between"
        style={{
          background: 'linear-gradient(to top, rgba(11, 7, 20, 0.85), transparent)',
          pointerEvents: 'none'
        }}
      >
        <div className="d-flex align-items-center gap-1 overflow-hidden">
          <span
            className="text-truncate fw-medium"
            style={{ color: '#F5F3FF', fontSize: '0.75rem', maxWidth: '120px' }}
          >
            {username}
          </span>
          {isLocal && (
            <span
              className="badge px-1 py-0 rounded"
              style={{ backgroundColor: '#38294D', color: '#A78BFA', fontSize: '0.65rem' }}
            >
              You
            </span>
          )}
        </div>

        {/* Mic Status */}
        <div className="d-flex align-items-center">
          {isMuted ? (
            <div
              className="rounded-circle d-flex align-items-center justify-content-center"
              style={{
                width: 20,
                height: 20,
                backgroundColor: 'rgba(239, 68, 68, 0.85)',
                color: '#FFF'
              }}
              title="Microphone is muted"
            >
              <MicOff size={11} />
            </div>
          ) : null}
        </div>
      </div>
    </div>
  );
};
