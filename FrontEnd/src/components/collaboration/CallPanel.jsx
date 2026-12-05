import React, { useState } from 'react';
import {
  Video,
  Users,
  Maximize2,
  Minimize2,
  X,
  ShieldCheck,
  Mic,
  Camera
} from 'lucide-react';
import { VideoGrid } from './VideoGrid';
import { ScreenShareView } from './ScreenShareView';
import { CallControls } from './CallControls';
import { ParticipantList } from './ParticipantList';

export const CallPanel = ({
  webrtcState,
  currentUser,
  roomCode,
  isDocked = true,
  onClose,
  onToggleDock
}) => {
  const [subView, setSubView] = useState('video'); // 'video' or 'participants'

  const {
    localStream,
    screenStream,
    remoteStreams,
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
    remoteParticipants,
    activeCallCount,
    activeSpeakerId,
    joinCall,
    leaveCall,
    toggleAudio,
    toggleVideo,
    toggleScreenShare
  } = webrtcState;

  // Determine if anyone is sharing their screen
  const remoteSharingUser = Object.values(remoteParticipants).find((p) => p.isScreenSharing);
  const isSomeoneSharingScreen = isScreenSharing || !!remoteSharingUser;

  let activeScreenStream = null;
  let activePresenterName = '';
  let isLocalPresenter = false;

  if (isScreenSharing && screenStream) {
    activeScreenStream = screenStream;
    activePresenterName = 'You';
    isLocalPresenter = true;
  } else if (remoteSharingUser && remoteStreams[remoteSharingUser.userId]) {
    activeScreenStream = remoteStreams[remoteSharingUser.userId];
    activePresenterName = remoteSharingUser.username || 'Collaborator';
    isLocalPresenter = false;
  }

  return (
    <div
      className="d-flex flex-column h-100 w-100 overflow-hidden"
      style={{
        backgroundColor: '#0B0714',
        borderLeft: isDocked ? '1px solid #38294D' : 'none'
      }}
    >
      {/* Top Header */}
      <div
        className="d-flex align-items-center justify-content-between p-2 px-3 border-bottom"
        style={{ backgroundColor: '#120D1F', borderColor: '#38294D' }}
      >
        <div className="d-flex align-items-center gap-2">
          <div
            className="rounded d-flex align-items-center justify-content-center"
            style={{ width: 26, height: 26, backgroundColor: '#8B5CF6', color: '#FFF' }}
          >
            <Video size={14} />
          </div>
          <div>
            <span className="fw-semibold text-white small">Video & Audio Call</span>
            {isInCall && (
              <span className="badge rounded-pill bg-success p-1 ms-2" style={{ width: 7, height: 7 }} />
            )}
          </div>
        </div>

        {/* Header Actions */}
        <div className="d-flex align-items-center gap-1">
          {isInCall && (
            <div className="btn-group btn-group-sm me-2">
              <button
                className={`btn btn-xs py-1 px-2 ${subView === 'video' ? 'btn-purple-gradient' : 'btn-outline-secondary'}`}
                style={{ fontSize: '0.7rem' }}
                onClick={() => setSubView('video')}
                title="Video Grid View"
              >
                <Video size={12} className="me-1" /> Grid
              </button>
              <button
                className={`btn btn-xs py-1 px-2 ${subView === 'participants' ? 'btn-purple-gradient' : 'btn-outline-secondary'}`}
                style={{ fontSize: '0.7rem' }}
                onClick={() => setSubView('participants')}
                title="Participant List"
              >
                <Users size={12} className="me-1" /> ({1 + Object.keys(remoteParticipants).length})
              </button>
            </div>
          )}

          {onToggleDock && (
            <button
              className="btn btn-sm btn-link text-muted p-1"
              onClick={onToggleDock}
              title={isDocked ? 'Undock to Floating Window' : 'Dock to Sidebar'}
            >
              {isDocked ? <Maximize2 size={14} /> : <Minimize2 size={14} />}
            </button>
          )}

          {onClose && (
            <button
              className="btn btn-sm btn-link text-muted p-1"
              onClick={onClose}
              title="Close Call Panel"
            >
              <X size={15} />
            </button>
          )}
        </div>
      </div>

      {/* Main Content Area */}
      <div className="flex-1 overflow-auto d-flex flex-column" style={{ minHeight: '200px' }}>
        {!isInCall ? (
          // Pre-call Lobby / Welcome State
          <div className="d-flex flex-column align-items-center justify-content-center h-100 p-4 text-center my-auto">
            <div
              className="rounded-circle d-flex align-items-center justify-content-center mb-3 shadow"
              style={{
                width: 64,
                height: 64,
                backgroundColor: '#171025',
                border: '2px solid #8B5CF6',
                color: '#8B5CF6'
              }}
            >
              <Video size={30} />
            </div>

            <h6 className="text-white fw-bold mb-1">Collaboration Room Call</h6>
            <p className="small mb-3" style={{ color: '#A89BBE', maxWidth: '280px', fontSize: '0.8rem' }}>
              Communicate face-to-face and share your screen with room teammates in real time while editing code.
            </p>

            {/* Hardware Status Pills */}
            <div className="d-flex align-items-center gap-2 mb-3">
              <span
                className="badge rounded-pill d-inline-flex align-items-center gap-1 px-2 py-1"
                style={{
                  backgroundColor: hasCamera ? 'rgba(16, 185, 129, 0.15)' : 'rgba(239, 68, 68, 0.15)',
                  color: hasCamera ? '#10B981' : '#EF4444',
                  fontSize: '0.7rem'
                }}
              >
                <Camera size={11} /> {hasCamera ? 'Camera ready' : 'No camera'}
              </span>

              <span
                className="badge rounded-pill d-inline-flex align-items-center gap-1 px-2 py-1"
                style={{
                  backgroundColor: hasMicrophone ? 'rgba(16, 185, 129, 0.15)' : 'rgba(239, 68, 68, 0.15)',
                  color: hasMicrophone ? '#10B981' : '#EF4444',
                  fontSize: '0.7rem'
                }}
              >
                <Mic size={11} /> {hasMicrophone ? 'Mic ready' : 'No mic'}
              </span>
            </div>

            {/* Error Message if any */}
            {(mediaError || screenError) && (
              <div
                className="alert alert-danger py-1 px-2 small mb-3 text-start w-100"
                style={{ fontSize: '0.75rem', backgroundColor: 'rgba(220, 38, 38, 0.15)', border: '1px solid #DC2626' }}
              >
                {mediaError || screenError}
              </div>
            )}

            <CallControls
              isInCall={false}
              isConnecting={isConnecting}
              connectionState={connectionState}
              onJoinCall={joinCall}
            />

            <div className="d-flex align-items-center gap-1 mt-2 text-muted small" style={{ fontSize: '0.72rem' }}>
              <ShieldCheck size={12} color="#10B981" />
              <span>Peer-to-peer WebRTC encrypted stream</span>
            </div>
          </div>
        ) : subView === 'participants' ? (
          // Participants List View
          <ParticipantList
            currentUser={currentUser}
            audioEnabled={audioEnabled}
            videoEnabled={videoEnabled}
            isScreenSharing={isScreenSharing}
            remoteParticipants={remoteParticipants}
          />
        ) : isSomeoneSharingScreen && activeScreenStream ? (
          // Screen Sharing View
          <ScreenShareView
            sharingStream={activeScreenStream}
            presenterName={activePresenterName}
            isLocalSharing={isLocalPresenter}
            onStopSharing={toggleScreenShare}
            localStream={localStream}
            remoteStreams={remoteStreams}
            remoteParticipants={remoteParticipants}
            currentUser={currentUser}
            audioEnabled={audioEnabled}
            videoEnabled={videoEnabled}
          />
        ) : (
          // Standard Video Grid View
          <VideoGrid
            localStream={localStream}
            screenStream={screenStream}
            remoteStreams={remoteStreams}
            remoteParticipants={remoteParticipants}
            currentUser={currentUser}
            audioEnabled={audioEnabled}
            videoEnabled={videoEnabled}
            isScreenSharing={isScreenSharing}
            activeSpeakerId={activeSpeakerId}
          />
        )}
      </div>

      {/* Footer Call Controls */}
      {isInCall && (
        <CallControls
          isInCall={isInCall}
          isConnecting={isConnecting}
          audioEnabled={audioEnabled}
          videoEnabled={videoEnabled}
          isScreenSharing={isScreenSharing}
          connectionState={connectionState}
          onToggleAudio={toggleAudio}
          onToggleVideo={toggleVideo}
          onToggleScreenShare={toggleScreenShare}
          onLeaveCall={leaveCall}
        />
      )}
    </div>
  );
};
