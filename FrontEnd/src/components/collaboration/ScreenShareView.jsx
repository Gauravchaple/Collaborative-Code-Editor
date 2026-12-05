import React, { useRef, useEffect } from 'react';
import { Monitor, MonitorOff } from 'lucide-react';
import { VideoTile } from './VideoTile';

export const ScreenShareView = ({
  sharingStream,
  presenterName = 'Screen Share',
  isLocalSharing = false,
  onStopSharing,
  localStream,
  remoteStreams = {},
  remoteParticipants = {},
  currentUser,
  audioEnabled = true,
  videoEnabled = true
}) => {
  const screenVideoRef = useRef(null);

  useEffect(() => {
    if (screenVideoRef.current && sharingStream) {
      screenVideoRef.current.srcObject = sharingStream;
      screenVideoRef.current.play().catch((err) => {
        console.warn('Screen video autoplay blocked:', err);
      });
    }
  }, [sharingStream]);

  const remoteUserIds = Object.keys(remoteStreams);
  const myUsername = currentUser?.name || currentUser?.fullName || currentUser?.email || 'You';

  return (
    <div className="d-flex flex-column h-100 w-100 overflow-hidden" style={{ backgroundColor: '#0B0714' }}>
      {/* Primary Spotlight: Screen Share Video */}
      <div
        className="position-relative flex-1 d-flex align-items-center justify-content-center overflow-hidden"
        style={{
          backgroundColor: '#000',
          borderBottom: '1px solid #38294D',
          minHeight: '220px'
        }}
      >
        <video
          ref={screenVideoRef}
          autoPlay
          playsInline
          muted={isLocalSharing}
          className="w-100 h-100"
          style={{ objectFit: 'contain' }}
        />

        {/* Presenter Header Overlay */}
        <div
          className="position-absolute top-0 start-0 end-0 p-2 d-flex align-items-center justify-content-between"
          style={{
            background: 'linear-gradient(to bottom, rgba(11, 7, 20, 0.85), transparent)'
          }}
        >
          <div className="d-flex align-items-center gap-2">
            <span
              className="badge d-inline-flex align-items-center gap-1 px-2 py-1 shadow"
              style={{ backgroundColor: '#8B5CF6', color: '#FFF', fontSize: '0.75rem' }}
            >
              <Monitor size={12} />
              <span>{isLocalSharing ? 'You are presenting' : `${presenterName} is presenting`}</span>
            </span>
          </div>

          {isLocalSharing && (
            <button
              className="btn btn-sm btn-danger d-flex align-items-center gap-1 shadow px-2 py-1"
              style={{ fontSize: '0.75rem' }}
              onClick={onStopSharing}
              title="Stop sharing your screen"
            >
              <MonitorOff size={13} />
              <span>Stop Presenting</span>
            </button>
          )}
        </div>
      </div>

      {/* Participant Video Strip (Bottom scrollable strip) */}
      <div
        className="d-flex align-items-center gap-2 p-2 overflow-x-auto"
        style={{
          backgroundColor: '#120D1F',
          minHeight: '110px',
          maxHeight: '130px',
          borderTop: '1px solid #38294D'
        }}
      >
        {/* Local Participant Tile */}
        <div style={{ width: '140px', minWidth: '140px' }}>
          <VideoTile
            stream={localStream}
            username={myUsername}
            isLocal={true}
            isMuted={!audioEnabled}
            isVideoOff={!videoEnabled}
            isScreenSharing={isLocalSharing}
            color="#8B5CF6"
          />
        </div>

        {/* Remote Participant Tiles */}
        {remoteUserIds.map((userId) => {
          const stream = remoteStreams[userId];
          const participant = remoteParticipants[userId] || {};

          return (
            <div key={userId} style={{ width: '140px', minWidth: '140px' }}>
              <VideoTile
                stream={stream}
                username={participant.username || `User ${userId.slice(0, 4)}`}
                isLocal={false}
                isMuted={participant.audioEnabled === false}
                isVideoOff={participant.videoEnabled === false}
                isScreenSharing={!!participant.isScreenSharing}
                color={participant.color || '#A78BFA'}
              />
            </div>
          );
        })}
      </div>
    </div>
  );
};
