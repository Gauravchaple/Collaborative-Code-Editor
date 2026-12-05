import test from 'node:test';
import assert from 'node:assert/strict';

import { WebSocketService } from '../src/services/websocketService.js';
import { bindMonacoEditorHandlers } from '../src/utils/monacoBindings.js';
import {
  applyRemoteCursorDecorations,
  buildRemoteCursorDecorations,
  clampCursorPositionToModel,
  createCursorThrottle,
  pruneDisconnectedCursors,
  resolveCollaboratorColorIndex,
  upsertRemoteCursor
} from '../src/utils/remoteCursors.js';

function createJwt(expSeconds) {
  const h = Buffer.from(JSON.stringify({ alg: 'HS256' })).toString('base64url');
  const p = Buffer.from(JSON.stringify({ sub: 'alice@codecollab.io', exp: expSeconds })).toString('base64url');
  return `${h}.${p}.sig`;
}

function createFakeMonacoEditor({ lineCount = 20, maxColumn = 80 } = {}) {
  let cursorCb = null;
  let disposed = false;
  let decorationCounter = 0;
  let activeDecorations = [];
  const decorationCalls = [];

  class FakeRange {
    constructor(startLineNumber, startColumn, endLineNumber, endColumn) {
      this.startLineNumber = startLineNumber;
      this.startColumn = startColumn;
      this.endLineNumber = endLineNumber;
      this.endColumn = endColumn;
    }
  }

  const monaco = {
    KeyMod: { CtrlCmd: 2048 },
    KeyCode: { KeyS: 49 },
    Range: FakeRange,
    editor: {
      TrackedRangeStickiness: { NeverGrowsWhenTypingAtEdges: 1 }
    }
  };

  const editor = {
    getValue: () => 'line1\nline2',
    getModel: () => ({
      getLineCount: () => lineCount,
      getLineMaxColumn: () => maxColumn
    }),
    addAction: () => ({ dispose() {} }),
    onDidChangeCursorPosition(cb) {
      cursorCb = cb;
      disposed = false;
      return {
        dispose() {
          disposed = true;
          cursorCb = null;
        }
      };
    },
    deltaDecorations(oldIds, newDecorations) {
      decorationCalls.push({ oldIds: [...oldIds], newDecorations });
      const nextIds = newDecorations.map(() => `dec-${++decorationCounter}`);
      activeDecorations = newDecorations;
      return nextIds;
    },
    triggerCursor(lineNumber, column) {
      cursorCb?.({ position: { lineNumber, column } });
    },
    get activeDecorations() {
      return activeDecorations;
    },
    get decorationCalls() {
      return decorationCalls;
    },
    get isCursorDisposed() {
      return disposed;
    }
  };

  return { editor, monaco };
}

test('Stage 6.3 - Publishing local cursor movements throttles rapid moves and sends STOMP /cursor frames', async () => {
  const token = createJwt(Math.floor(Date.now() / 1000) + 3600);
  const published = [];
  let clientConfig = null;

  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: (cfg) => {
      clientConfig = cfg;
      return {
        connectHeaders: cfg.connectHeaders,
        reconnectDelay: cfg.reconnectDelay,
        activate() {},
        deactivate() {},
        subscribe: () => ({ unsubscribe() {} }),
        publish: (frame) => published.push(frame)
      };
    }
  });

  ws.connect('cc-cur1', { id: 1, fullName: 'Alice' }, {
    onCursorMove: () => {}
  });
  clientConfig.onConnect();

  let now = 1000;
  const throttle = createCursorThrottle(
    ({ fileId, lineNumber, column }) => {
      ws.sendCursorMove('cc-cur1', { id: 1, fullName: 'Alice' }, fileId, lineNumber, column);
    },
    80,
    () => now
  );

  const { editor, monaco } = createFakeMonacoEditor();
  const activeFileIdRef = { current: 55 };
  const cleanup = bindMonacoEditorHandlers({
    editor,
    monaco,
    activeFileIdRef,
    saveFileRef: { current: () => {} },
    onCursorPositionChangeRef: {
      current: (pos) => throttle.emit(pos)
    }
  });

  // Burst of rapid cursor movements within 80ms window
  editor.triggerCursor(1, 2); // Leading emission runs immediately
  now = 1020;
  editor.triggerCursor(1, 3);
  now = 1030;
  editor.triggerCursor(4, 10); // Trailing timer should flush this final resting position

  // Ignore /join frame at index 0
  const cursorFramesImmediate = published.filter((f) => f.destination.endsWith('/cursor'));
  assert.equal(cursorFramesImmediate.length, 1);
  assert.equal(cursorFramesImmediate[0].destination, '/app/room/CC-CUR1/cursor');
  assert.deepEqual(JSON.parse(cursorFramesImmediate[0].body), {
    type: 'CURSOR_MOVE',
    roomCode: 'CC-CUR1',
    fileId: 55,
    sender: 'Alice',
    senderId: 1,
    lineNumber: 1,
    column: 2,
    userColor: null
  });

  // Wait for trailing throttle flush (~80ms)
  await new Promise((r) => setTimeout(r, 110));
  const cursorFramesAfterFlush = published.filter((f) => f.destination.endsWith('/cursor'));
  assert.equal(cursorFramesAfterFlush.length, 2);
  const lastPayload = JSON.parse(cursorFramesAfterFlush[1].body);
  assert.equal(lastPayload.lineNumber, 4);
  assert.equal(lastPayload.column, 10);

  // Duplicate same coordinate is suppressed
  now = 2000;
  editor.triggerCursor(4, 10);
  assert.equal(published.filter((f) => f.destination.endsWith('/cursor')).length, 2);

  throttle.cancel();
  cleanup();
});

test('Stage 6.3 - Receiving remote cursor updates renders Monaco decorations with consistent identity and ignores own cursor', () => {
  const token = createJwt(Math.floor(Date.now() / 1000) + 3600);
  let clientConfig = null;
  let cursorSubHandler = null;
  const receivedCursors = [];

  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: (cfg) => {
      clientConfig = cfg;
      return {
        connectHeaders: cfg.connectHeaders,
        reconnectDelay: cfg.reconnectDelay,
        activate() {},
        deactivate() {},
        subscribe(dest, cb) {
          if (dest.endsWith('/cursor')) {
            cursorSubHandler = cb;
          }
          return { unsubscribe() {} };
        },
        publish() {}
      };
    }
  });

  const alice = { id: 1, fullName: 'Alice' };
  ws.connect('CC-CUR2', alice, {
    onCursorMove: (msg) => receivedCursors.push(msg)
  });
  clientConfig.onConnect();

  cursorSubHandler({
    body: JSON.stringify({
      type: 'CURSOR_MOVE',
      roomCode: 'CC-CUR2',
      fileId: 12,
      sender: 'Alice',
      senderId: 1,
      lineNumber: 2,
      column: 5,
      userColor: '#4ade80'
    })
  });
  cursorSubHandler({
    body: JSON.stringify({
      type: 'CURSOR_MOVE',
      roomCode: 'CC-CUR2',
      fileId: 12,
      sender: 'Bob Collaborator',
      senderId: 2,
      lineNumber: 7,
      column: 14,
      userColor: '#f472b6'
    })
  });

  let state = {};
  receivedCursors.forEach((msg) => {
    state = upsertRemoteCursor(state, msg, alice);
  });

  // Own cursor (senderId 1) ignored; Bob (senderId 2) tracked
  assert.equal(state['1'], undefined);
  assert.equal(state['2'].sender, 'Bob Collaborator');
  assert.equal(state['2'].colorIndex, resolveCollaboratorColorIndex(2, '#f472b6'));

  const { editor, monaco } = createFakeMonacoEditor({ lineCount: 30, maxColumn: 60 });
  let ids = applyRemoteCursorDecorations({
    editor,
    monaco,
    previousDecorationIds: [],
    remoteCursors: state,
    activeFileId: 12
  });

  assert.equal(ids.length, 1);
  assert.equal(editor.activeDecorations.length, 1);
  assert.equal(editor.activeDecorations[0].options.after.content, ' Bob Collaborator ');
  assert.match(editor.activeDecorations[0].options.className, /remote-cursor-color-2/);
  assert.equal(editor.activeDecorations[0].range.startLineNumber, 7);
  assert.equal(editor.activeDecorations[0].range.startColumn, 14);

  // Switching activeFileId to file 99 removes file 12's cursor decoration
  ids = applyRemoteCursorDecorations({
    editor,
    monaco,
    previousDecorationIds: ids,
    remoteCursors: state,
    activeFileId: 99
  });
  assert.equal(ids.length, 0);
  assert.equal(editor.activeDecorations.length, 0);
});

test('Stage 6.3 - Removing cursors on user leave/disconnect and clearing Monaco decorations & listeners on cleanup', () => {
  const me = { id: 1 };
  let cursors = {};
  cursors = upsertRemoteCursor(cursors, {
    type: 'CURSOR_MOVE',
    fileId: 10,
    senderId: 2,
    sender: 'Bob',
    lineNumber: 3,
    column: 4,
    userColor: '#f472b6'
  }, me);
  cursors = upsertRemoteCursor(cursors, {
    type: 'CURSOR_MOVE',
    fileId: 10,
    senderId: 3,
    sender: 'Carol',
    lineNumber: 9,
    column: 1,
    userColor: '#fbbf24'
  }, me);

  const { editor, monaco } = createFakeMonacoEditor();
  let ids = applyRemoteCursorDecorations({
    editor,
    monaco,
    previousDecorationIds: [],
    remoteCursors: cursors,
    activeFileId: 10
  });
  assert.equal(ids.length, 2);

  // Bob disconnects -> presence only contains Alice (1) and Carol (3)
  cursors = pruneDisconnectedCursors(cursors, [{ userId: 1 }, { userId: 3 }]);
  assert.equal(cursors['2'], undefined);
  assert.ok(cursors['3']);

  ids = applyRemoteCursorDecorations({
    editor,
    monaco,
    previousDecorationIds: ids,
    remoteCursors: cursors,
    activeFileId: 10
  });
  assert.equal(ids.length, 1);
  assert.equal(editor.activeDecorations[0].options.after.content, ' Carol ');

  // Full cleanup clears decorations and disposes Monaco cursor listener
  const cleanup = bindMonacoEditorHandlers({
    editor,
    monaco,
    activeFileIdRef: { current: 10 },
    saveFileRef: { current: () => {} },
    onCursorPositionChangeRef: { current: () => {} }
  });
  ids = editor.deltaDecorations(ids, []);
  cleanup();
  assert.equal(ids.length, 0);
  assert.equal(editor.activeDecorations.length, 0);
  assert.equal(editor.isCursorDisposed, true);
});

test('Stage 6.3 - Rejects invalid cursor payloads and clamps out-of-bounds Monaco ranges safely', () => {
  const me = { userId: 10 };
  const initial = {};

  for (const invalid of [
    null,
    undefined,
    { type: 'CODE_CHANGE', senderId: 2, fileId: 1, lineNumber: 1, column: 1 },
    { type: 'CURSOR_MOVE', senderId: 2, fileId: null, lineNumber: 1, column: 1 },
    { type: 'CURSOR_MOVE', senderId: 2, fileId: 1, lineNumber: 0, column: 1 },
    { type: 'CURSOR_MOVE', senderId: 2, fileId: 1, lineNumber: 1, column: 0 },
    { type: 'CURSOR_MOVE', senderId: 2, fileId: 1, lineNumber: -5, column: 3 },
    { type: 'CURSOR_MOVE', senderId: 2, fileId: 1, lineNumber: Number.NaN, column: 1 },
    { type: 'CURSOR_MOVE', senderId: 10, fileId: 1, lineNumber: 2, column: 2 } // own userId via userId field
  ]) {
    assert.deepEqual(upsertRemoteCursor(initial, invalid, me), initial);
  }

  // Out-of-bounds line/column against shorter local file model gets clamped safely
  const clamped = clampCursorPositionToModel(
    { getLineCount: () => 5, getLineMaxColumn: () => 12 },
    999,
    400
  );
  assert.deepEqual(clamped, { lineNumber: 5, column: 12 });

  const { editor, monaco } = createFakeMonacoEditor({ lineCount: 5, maxColumn: 12 });
  const state = upsertRemoteCursor({}, {
    type: 'CURSOR_MOVE',
    fileId: 7,
    senderId: 4,
    sender: '  Dana\n<script>  ',
    lineNumber: 250,
    column: 99,
    userColor: 'javascript:alert(1)'
  }, me);

  const decorations = buildRemoteCursorDecorations({
    remoteCursors: state,
    activeFileId: 7,
    model: editor.getModel(),
    monaco
  });

  assert.equal(decorations.length, 1);
  assert.equal(decorations[0].range.startLineNumber, 5);
  assert.equal(decorations[0].range.startColumn, 12);
  // Invalid non-hex color falls back deterministically to palette slot
  assert.equal(decorations[0].options.className, 'remote-cursor-caret remote-cursor-color-4');
});
