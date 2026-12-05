import React from 'react';
import { VideoTile } from './VideoTile';

export const VideoGrid = ({
  localStream,
  screenStream,
  remoteStreams = {},
  remoteParticipants = {},
  currentUser,
  audioEnabled = true,
  videoEnabled = true,
  isScreenSharing = false,
  activeSpeakerId = null
}) => {
  const remoteUserIds = Object.keys(remoteStreams);
  const totalStreamsCount = 1 + remoteUserIds.length; // Local + Remotes

  // Determine grid layout columns based on participant count
  let gridTemplate = '1fr';
  if (totalStreamsCount === 2) {
    gridTemplate = 'repeat(auto-fit, minmax(220px, 1fr))';
  } else if (totalStreamsCount >= 3) {
    gridTemplate = 'repeat(auto-fit, minmax(200px, 1fr))';
  }

  const myUserId = String(currentUser?.id || currentUser?.userId || 'me');
  const myUsername = currentUser?.name || currentUser?.fullName || currentUser?.email || 'You';

  return (
    <div
      className="w-100 p-2 overflow-auto"
      style={{
        display: 'grid',
        gridTemplateColumns: gridTemplate,
        gap: '8px',
        alignContent: 'start',
        maxHeight: '100%'
      }}
    >
      {/* Local Video Tile */}
      <VideoTile
        stream={isScreenSharing && screenStream ? screenStream : localStream}
        username={myUsername}
        isLocal={true}
        isMuted={!audioEnabled}
        isVideoOff={!videoEnabled && !isScreenSharing}
        isScreenSharing={isScreenSharing}
        isSpeaking={activeSpeakerId === myUserId}
        color="#8B5CF6"
      />

      {/* Remote Video Tiles */}
      {remoteUserIds.map((userId) => {
        const stream = remoteStreams[userId];
        const participant = remoteParticipants[userId] || {};
        const isMuted = participant.audioEnabled === false;
        const isVideoOff = participant.videoEnabled === false;
        const isRemoteScreenSharing = !!participant.isScreenSharing;

        return (
          <VideoTile
            key={userId}
            stream={stream}
            username={participant.username || `User ${userId.slice(0, 5)}`}
            isLocal={false}
            isMuted={isMuted}
            isVideoOff={isVideoOff}
            isScreenSharing={isRemoteScreenSharing}
            isSpeaking={activeSpeakerId === userId}
            color={participant.color || '#A78BFA'}
          />
        );
      })}
    </div>
  );
};
