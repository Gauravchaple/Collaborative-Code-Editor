import React from 'react';
import {
  Mic,
  MicOff,
  Video,
  VideoOff,
  Monitor,
  MonitorOff,
  PhoneOff,
  Phone
} from 'lucide-react';

export const CallControls = ({
  isInCall,
  isConnecting,
  audioEnabled,
  videoEnabled,
  isScreenSharing,
  connectionState,
  onToggleAudio,
  onToggleVideo,
  onToggleScreenShare,
  onJoinCall,
  onLeaveCall
}) => {
  if (!isInCall) {
    return (
      <div className="d-flex align-items-center justify-content-center p-3">
        <button
          className="btn btn-purple-gradient d-flex align-items-center gap-2 px-4 py-2 rounded-pill shadow-lg"
          onClick={onJoinCall}
          disabled={isConnecting}
          title="Start or Join Collaboration Call"
        >
          {isConnecting ? (
            <>
              <span className="spinner-border spinner-border-sm" role="status" style={{ width: 14, height: 14 }} />
              <span>Connecting Call...</span>
            </>
          ) : (
            <>
              <Phone size={16} />
              <span className="fw-semibold">Join Call</span>
            </>
          )}
        </button>
      </div>
    );
  }

  // Helper for status badge style
  const getStatusBadge = () => {
    switch (connectionState) {
      case 'connected':
        return { label: 'Connected', color: '#10B981', bg: 'rgba(16, 185, 129, 0.15)' };
      case 'connecting':
        return { label: 'Connecting...', color: '#F59E0B', bg: 'rgba(245, 158, 11, 0.15)' };
      case 'reconnecting':
        return { label: 'Reconnecting...', color: '#EF4444', bg: 'rgba(239, 68, 68, 0.15)' };
      default:
        return { label: 'Disconnected', color: '#6B7280', bg: 'rgba(107, 114, 128, 0.15)' };
    }
  };

  const status = getStatusBadge();

  return (
    <div
      className="d-flex flex-column align-items-center gap-2 p-2 rounded-3"
      style={{
        backgroundColor: '#120D1F',
        borderTop: '1px solid #38294D'
      }}
    >
      {/* Control Buttons Strip */}
      <div className="d-flex align-items-center justify-content-center gap-2 flex-wrap">
        {/* Microphone Toggle */}
        <button
          type="button"
          className={`btn btn-sm rounded-circle d-flex align-items-center justify-content-center shadow-sm ${
            audioEnabled ? 'btn-outline-light' : 'btn-danger'
          }`}
          style={{
            width: 40,
            height: 40,
            backgroundColor: audioEnabled ? '#171025' : '#DC2626',
            borderColor: audioEnabled ? '#38294D' : '#EF4444',
            color: '#F5F3FF',
            transition: 'all 0.2s ease'
          }}
          onClick={onToggleAudio}
          title={audioEnabled ? 'Mute Microphone' : 'Unmute Microphone'}
        >
          {audioEnabled ? <Mic size={18} /> : <MicOff size={18} />}
        </button>

        {/* Camera Toggle */}
        <button
          type="button"
          className={`btn btn-sm rounded-circle d-flex align-items-center justify-content-center shadow-sm ${
            videoEnabled ? 'btn-outline-light' : 'btn-danger'
          }`}
          style={{
            width: 40,
            height: 40,
            backgroundColor: videoEnabled ? '#171025' : '#DC2626',
            borderColor: videoEnabled ? '#38294D' : '#EF4444',
            color: '#F5F3FF',
            transition: 'all 0.2s ease'
          }}
          onClick={onToggleVideo}
          title={videoEnabled ? 'Turn Camera Off' : 'Turn Camera On'}
        >
          {videoEnabled ? <Video size={18} /> : <VideoOff size={18} />}
        </button>

        {/* Screen Share Toggle */}
        <button
          type="button"
          className={`btn btn-sm rounded-circle d-flex align-items-center justify-content-center shadow-sm ${
            isScreenSharing ? 'btn-primary' : 'btn-outline-light'
          }`}
          style={{
            width: 40,
            height: 40,
            backgroundColor: isScreenSharing ? '#8B5CF6' : '#171025',
            borderColor: isScreenSharing ? '#A78BFA' : '#38294D',
            color: '#F5F3FF',
            transition: 'all 0.2s ease'
          }}
          onClick={onToggleScreenShare}
          title={isScreenSharing ? 'Stop Screen Sharing' : 'Share Screen'}
        >
          {isScreenSharing ? <MonitorOff size={18} /> : <Monitor size={18} />}
        </button>

        {/* Leave Call Button */}
        <button
          type="button"
          className="btn btn-sm btn-danger rounded-circle d-flex align-items-center justify-content-center shadow-sm"
          style={{
            width: 40,
            height: 40,
            backgroundColor: '#DC2626',
            borderColor: '#EF4444',
            color: '#FFF',
            transition: 'all 0.2s ease'
          }}
          onClick={onLeaveCall}
          title="Leave Call"
        >
          <PhoneOff size={18} />
        </button>
      </div>

      {/* Status indicator */}
      <div className="d-flex align-items-center gap-2">
        <span
          className="badge rounded-pill d-inline-flex align-items-center gap-1 px-2 py-1"
          style={{
            backgroundColor: status.bg,
            color: status.color,
            fontSize: '0.7rem',
            border: `1px solid ${status.color}40`
          }}
        >
          <span
            style={{
              width: 6,
              height: 6,
              borderRadius: '50%',
              backgroundColor: status.color,
              display: 'inline-block'
            }}
          />
          {status.label}
        </span>
      </div>
    </div>
  );
};
