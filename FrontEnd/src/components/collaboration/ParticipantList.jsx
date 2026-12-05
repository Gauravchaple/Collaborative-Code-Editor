import React from 'react';
import { Mic, MicOff, Video, VideoOff, Monitor } from 'lucide-react';

export const ParticipantList = ({
  currentUser,
  audioEnabled = true,
  videoEnabled = true,
  isScreenSharing = false,
  remoteParticipants = {}
}) => {
  const myUsername = currentUser?.name || currentUser?.fullName || currentUser?.email || 'You';
  const remoteEntries = Object.values(remoteParticipants);

  return (
    <div className="d-flex flex-column gap-2 p-2" style={{ backgroundColor: '#120D1F' }}>
      <div className="small text-uppercase fw-semibold mb-1" style={{ color: '#A89BBE', fontSize: '0.7rem' }}>
        In Call ({1 + remoteEntries.length})
      </div>

      {/* Local User Row */}
      <div
        className="d-flex align-items-center justify-content-between p-2 rounded-3"
        style={{
          backgroundColor: '#171025',
          border: '1px solid #38294D'
        }}
      >
        <div className="d-flex align-items-center gap-2 overflow-hidden me-2">
          <div
            className="rounded-circle d-flex align-items-center justify-content-center fw-bold"
            style={{
              width: 30,
              height: 30,
              backgroundColor: '#8B5CF6',
              color: '#0B0714',
              fontSize: '0.85rem'
            }}
          >
            {myUsername[0].toUpperCase()}
          </div>
          <div className="d-flex align-items-center gap-1 overflow-hidden">
            <span className="small text-white text-truncate fw-medium">{myUsername}</span>
            <span className="badge px-1 py-0 rounded" style={{ backgroundColor: '#38294D', color: '#A78BFA', fontSize: '0.65rem' }}>
              You
            </span>
          </div>
        </div>

        {/* Status icons */}
        <div className="d-flex align-items-center gap-2">
          {isScreenSharing && (
            <span title="Sharing screen">
              <Monitor size={14} color="#8B5CF6" />
            </span>
          )}
          {videoEnabled ? (
            <Video size={14} color="#A78BFA" />
          ) : (
            <VideoOff size={14} color="#6B7280" />
          )}
          {audioEnabled ? (
            <Mic size={14} color="#10B981" />
          ) : (
            <MicOff size={14} color="#EF4444" />
          )}
        </div>
      </div>

      {/* Remote Participants Rows */}
      {remoteEntries.map((p) => {
        const isMuted = p.audioEnabled === false;
        const isVideoOff = p.videoEnabled === false;
        const isSharing = !!p.isScreenSharing;

        return (
          <div
            key={p.userId}
            className="d-flex align-items-center justify-content-between p-2 rounded-3"
            style={{
              backgroundColor: '#171025',
              border: '1px solid #38294D'
            }}
          >
            <div className="d-flex align-items-center gap-2 overflow-hidden me-2">
              <div
                className="rounded-circle d-flex align-items-center justify-content-center fw-bold"
                style={{
                  width: 30,
                  height: 30,
                  backgroundColor: p.color || '#A78BFA',
                  color: '#0B0714',
                  fontSize: '0.85rem'
                }}
              >
                {(p.username || 'U')[0].toUpperCase()}
              </div>
              <span className="small text-white text-truncate fw-medium">{p.username || 'Collaborator'}</span>
            </div>

            {/* Status icons */}
            <div className="d-flex align-items-center gap-2">
              {isSharing && (
                <span title="Sharing screen">
                  <Monitor size={14} color="#8B5CF6" />
                </span>
              )}
              {!isVideoOff ? (
                <Video size={14} color="#A78BFA" />
              ) : (
                <VideoOff size={14} color="#6B7280" />
              )}
              {!isMuted ? (
                <Mic size={14} color="#10B981" />
              ) : (
                <MicOff size={14} color="#EF4444" />
              )}
            </div>
          </div>
        );
      })}
    </div>
  );
};
