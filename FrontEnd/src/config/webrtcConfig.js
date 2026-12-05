/**
 * WebRTC ICE Server Configuration
 * Configurable via Vite environment variables:
 * - VITE_STUN_URL
 * - VITE_TURN_URL
 * - VITE_TURN_USERNAME
 * - VITE_TURN_CREDENTIAL
 */
export const getIceServers = () => {
  const stunUrl = import.meta.env?.VITE_STUN_URL || 'stun:stun.l.google.com:19302';
  const turnUrl = import.meta.env?.VITE_TURN_URL;
  const turnUsername = import.meta.env?.VITE_TURN_USERNAME;
  const turnCredential = import.meta.env?.VITE_TURN_CREDENTIAL;

  const iceServers = [
    { urls: stunUrl }
  ];

  if (turnUrl) {
    const turnEntry = { urls: turnUrl };
    if (turnUsername) turnEntry.username = turnUsername;
    if (turnCredential) turnEntry.credential = turnCredential;
    iceServers.push(turnEntry);
  }

  return iceServers;
};

export const defaultRtcConfiguration = {
  iceServers: getIceServers(),
  iceCandidatePoolSize: 10
};
