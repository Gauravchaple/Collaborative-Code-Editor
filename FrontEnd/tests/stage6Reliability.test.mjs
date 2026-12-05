import test from 'node:test';
import assert from 'node:assert/strict';

import {
  resolveCameraVideoTrack,
  restoreCameraTrackOnPeers,
  stopMediaStreamTracks
} from '../src/utils/webrtcSignal.js';
import {
  formatSafeAuthErrorDetail,
  handleBackExitDecision,
  resolvePanelConnectionState
} from '../src/utils/roomLifecycle.js';

function createFakeTrack(kind, id, { readyState = 'live' } = {}) {
  const track = {
    kind,
    id,
    readyState,
    stopCount: 0,
    onended: () => {}
  };
  track.stop = () => {
    track.stopCount += 1;
    track.readyState = 'ended';
  };
  return track;
}

function createFakeStream(tracks = []) {
  return {
    getTracks: () => tracks,
    getVideoTracks: () => tracks.filter((t) => t.kind === 'video')
  };
}

test('stopMediaStreamTracks clears onended listeners and stops every track cleanly', () => {
  const audioTrack = createFakeTrack('audio', 'a1');
  const videoTrack = createFakeTrack('video', 'v1');
  const stream = createFakeStream([audioTrack, videoTrack]);

  stopMediaStreamTracks(stream);

  assert.equal(audioTrack.stopCount, 1);
  assert.equal(videoTrack.stopCount, 1);
  assert.equal(audioTrack.onended, null);
  assert.equal(videoTrack.onended, null);
});

test('resolveCameraVideoTrack ignores ended tracks and reads latest stream getter', () => {
  const oldEndedTrack = createFakeTrack('video', 'old-v1', { readyState: 'ended' });
  const freshTrack = createFakeTrack('video', 'fresh-v2', { readyState: 'live' });

  let currentStream = createFakeStream([oldEndedTrack]);
  assert.equal(resolveCameraVideoTrack(() => currentStream), null);

  currentStream = createFakeStream([freshTrack]);
  assert.equal(resolveCameraVideoTrack(() => currentStream), freshTrack);
});

test('restoreCameraTrackOnPeers restores latest camera track instead of stale stream across peers', async () => {
  const staleTrack = createFakeTrack('video', 'stale-cam', { readyState: 'ended' });
  const latestTrack = createFakeTrack('video', 'latest-cam', { readyState: 'live' });

  let activeStream = createFakeStream([staleTrack]);

  const peer1Replaced = [];
  const peer2Replaced = [];

  const peer1 = {
    getSenders: () => [
      { track: { kind: 'audio' }, replaceTrack: async () => {} },
      {
        track: { kind: 'video' },
        replaceTrack: async (nextTrack) => {
          peer1Replaced.push(nextTrack);
        }
      }
    ]
  };
  const peer2FailingSender = {
    getSenders: () => [
      {
        track: null,
        replaceTrack: async () => {
          throw new Error('transceiver stopped');
        }
      }
    ]
  };
  const peer3 = {
    getSenders: () => [
      {
        track: { kind: 'video' },
        replaceTrack: async (nextTrack) => {
          peer2Replaced.push(nextTrack);
        }
      }
    ]
  };

  // Stream was replaced with a newer camera stream before screen share ended
  activeStream = createFakeStream([latestTrack]);

  await restoreCameraTrackOnPeers(
    new Map([
      ['u1', peer1],
      ['u2', peer2FailingSender],
      ['u3', peer3]
    ]),
    () => activeStream
  );

  assert.deepEqual(peer1Replaced, [latestTrack]);
  assert.deepEqual(peer2Replaced, [latestTrack]);
});

test('resolvePanelConnectionState distinguishes connecting from disconnected', () => {
  assert.equal(resolvePanelConnectionState(true, 'connected'), 'connected');
  assert.equal(resolvePanelConnectionState(false, 'connecting'), 'connecting');
  assert.equal(resolvePanelConnectionState(false, 'disconnected'), 'disconnected');
  assert.equal(resolvePanelConnectionState(false, 'connected'), 'disconnected');
  // Legacy fallback when connectionStatus is omitted
  assert.equal(resolvePanelConnectionState(true), 'connected');
  assert.equal(resolvePanelConnectionState(false), 'connecting');
});

test('handleBackExitDecision preserves leave failure warning and avoids false server-leave claims', () => {
  const failedResult = {
    left: false,
    httpLeaveCompleted: false,
    error: { response: { status: 503, data: { message: 'Room leave timed out' } } }
  };

  const stayDecision = handleBackExitDecision({
    exitResult: failedResult,
    confirmForceLeave: () => false
  });
  assert.equal(stayDecision.shouldNavigate, false);
  assert.equal(stayDecision.serverLeft, false);
  assert.equal(stayDecision.forceNavigated, false);
  assert.equal(stayDecision.warningMessage, 'Room leave timed out');

  let receivedConfirmMessage = null;
  const forceDecision = handleBackExitDecision({
    exitResult: failedResult,
    confirmForceLeave: (msg) => {
      receivedConfirmMessage = msg;
      return true;
    }
  });
  assert.equal(receivedConfirmMessage, 'Room leave timed out');
  assert.equal(forceDecision.shouldNavigate, true);
  assert.equal(forceDecision.serverLeft, false);
  assert.equal(forceDecision.forceNavigated, true);

  const cleanDecision = handleBackExitDecision({
    exitResult: { left: true, httpLeaveCompleted: true, error: null },
    confirmForceLeave: () => {
      throw new Error('confirm should not run when leave succeeded');
    }
  });
  assert.equal(cleanDecision.shouldNavigate, true);
  assert.equal(cleanDecision.serverLeft, true);
  assert.equal(cleanDecision.forceNavigated, false);
  assert.equal(cleanDecision.warningMessage, null);
});

test('formatSafeAuthErrorDetail never leaks AxiosError config or Authorization headers', () => {
  const secretToken = 'Bearer super-secret-jwt-token-xyz';
  const axiosLikeError = {
    message: 'Request failed with status code 401',
    response: { status: 401 },
    config: {
      headers: {
        Authorization: secretToken
      }
    }
  };

  const formattedHttp = formatSafeAuthErrorDetail(axiosLikeError);
  assert.equal(formattedHttp, 'HTTP 401');
  assert.equal(formattedHttp.includes(secretToken), false);

  const networkError = {
    message: 'Network Error',
    config: {
      headers: {
        Authorization: secretToken
      }
    }
  };
  const formattedNetwork = formatSafeAuthErrorDetail(networkError);
  assert.equal(formattedNetwork, 'Network Error');
  assert.equal(formattedNetwork.includes(secretToken), false);

  assert.equal(formatSafeAuthErrorDetail(null), 'Unknown authentication error');
});
