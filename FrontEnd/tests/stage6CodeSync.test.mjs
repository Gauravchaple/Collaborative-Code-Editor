import test from 'node:test';
import assert from 'node:assert/strict';

import { WebSocketService } from '../src/services/websocketService.js';
import {
  applyIncomingCodeSync,
  createCodeSyncDebouncer,
  shouldEmitLocalCodeChange,
  shouldMarkRemoteSyncDirty
} from '../src/utils/codeSync.js';

function createJwt(expSeconds) {
  const h = Buffer.from(JSON.stringify({ alg: 'HS256' })).toString('base64url');
  const p = Buffer.from(JSON.stringify({ sub: 'alice@codecollab.io', exp: expSeconds })).toString('base64url');
  return `${h}.${p}.sig`;
}

test('Stage 6.4 - Debounced outbound code sync collapses rapid typing and transmits latest buffer content', async () => {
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

  const user = { id: 1, fullName: 'Alice' };
  ws.connect('cc-sync1', user, { onCodeSync: () => {} });
  clientConfig.onConnect();

  const debouncer = createCodeSyncDebouncer(({ fileId, content, sequence }) => {
    ws.sendCodeSync('cc-sync1', user, fileId, content, sequence);
  }, 40);

  debouncer.schedule(10, 'p');
  debouncer.schedule(10, 'pr');
  debouncer.schedule(10, 'print(1)');
  debouncer.schedule(20, 'file 20 content');
  assert.equal(debouncer.getPendingCount(), 2);

  // Before debounce timer fires, zero /code frames have been sent
  assert.equal(published.filter((f) => f.destination.endsWith('/code')).length, 0);

  await new Promise((r) => setTimeout(r, 75));

  const codeFrames = published.filter((f) => f.destination.endsWith('/code'));
  assert.equal(codeFrames.length, 2);
  assert.equal(debouncer.getPendingCount(), 0);

  const frame10 = JSON.parse(codeFrames[0].body);
  const frame20 = JSON.parse(codeFrames[1].body);
  assert.equal(frame10.fileId, 10);
  assert.equal(frame10.content, 'print(1)');
  assert.equal(frame10.sequence, 1);
  assert.equal(frame20.fileId, 20);
  assert.equal(frame20.content, 'file 20 content');
  assert.equal(frame20.sequence, 1);

  // Subsequent edit increments per-file sequence monotonically and supports cancel() cleanup
  debouncer.schedule(10, 'print(2)');
  debouncer.flushFile(10);
  const afterFlush = published.filter((f) => f.destination.endsWith('/code'));
  assert.equal(afterFlush.length, 3);
  assert.equal(JSON.parse(afterFlush[2].body).sequence, 2);

  debouncer.schedule(10, 'should be cancelled');
  assert.equal(debouncer.getPendingCount(), 1);
  debouncer.cancel();
  assert.equal(debouncer.getPendingCount(), 0);
  await new Promise((r) => setTimeout(r, 60));
  assert.equal(published.filter((f) => f.destination.endsWith('/code')).length, 3);
});

test('Stage 6.4 - Per-file sequence tracking rejects stale/out-of-order and duplicate updates', () => {
  const me = { id: 1 };
  const lastSequenceByFile = new Map();
  const lastContentByFile = new Map();
  let files = [
    { id: 10, content: 'initial' },
    { id: 20, content: 'other file' }
  ];

  // Sequence 2 arrives first on file 10 -> applied
  const r1 = applyIncomingCodeSync({
    msg: { type: 'CODE_CHANGE', fileId: 10, senderId: 2, content: 'v2', sequence: 2 },
    currentUser: me,
    currentFiles: files,
    lastSequenceByFile,
    lastContentByFile
  });
  assert.equal(r1.applied, true);
  assert.equal(r1.content, 'v2');
  files = [{ id: 10, content: r1.content }, { id: 20, content: 'other file' }];

  // Stale sequence 1 arrives late on file 10 -> rejected
  const stale = applyIncomingCodeSync({
    msg: { type: 'CODE_CHANGE', fileId: 10, senderId: 2, content: 'v1-old', sequence: 1 },
    currentUser: me,
    currentFiles: files,
    lastSequenceByFile,
    lastContentByFile
  });
  assert.equal(stale.applied, false);
  assert.equal(stale.reason, 'stale_sequence');

  // Duplicate content on file 10 (even with newer sequence 3) -> skipped to prevent redundant re-renders
  const dup = applyIncomingCodeSync({
    msg: { type: 'CODE_CHANGE', fileId: 10, senderId: 2, content: 'v2', sequence: 3 },
    currentUser: me,
    currentFiles: files,
    lastSequenceByFile,
    lastContentByFile
  });
  assert.equal(dup.applied, false);
  assert.equal(dup.reason, 'duplicate_content');
  assert.equal(lastSequenceByFile.get(10), 3);

  // Sequence 1 on file 20 is independent and applied cleanly
  const r20 = applyIncomingCodeSync({
    msg: { type: 'CODE_CHANGE', fileId: 20, senderId: 2, content: 'other v1', sequence: 1 },
    currentUser: me,
    currentFiles: files,
    lastSequenceByFile,
    lastContentByFile
  });
  assert.equal(r20.applied, true);

  // Self-echo is always ignored
  const echo = applyIncomingCodeSync({
    msg: { type: 'CODE_CHANGE', fileId: 10, senderId: 1, content: 'mine', sequence: 99 },
    currentUser: me,
    currentFiles: files,
    lastSequenceByFile,
    lastContentByFile
  });
  assert.equal(echo.applied, false);
  assert.equal(echo.reason, 'self_echo');
});

test('Stage 6.4 - Remote updates do not trigger outbound loops or mark non-owner guests dirty', () => {
  const ownerProject = { id: 50, ownerId: 1 };
  const ownerUser = { id: 1 };
  const guestUser = { id: 2 };

  // Non-owner guest is never marked locally dirty by remote updates; owner sees save indicator
  assert.equal(shouldMarkRemoteSyncDirty(ownerProject, guestUser), false);
  assert.equal(shouldMarkRemoteSyncDirty(null, guestUser), false);
  assert.equal(shouldMarkRemoteSyncDirty(ownerProject, ownerUser), true);

  // Monaco echoing back already-applied content does not re-emit outbound sync
  const suppressed = new Map([[10, 'remote update']]);
  assert.equal(
    shouldEmitLocalCodeChange({
      fileId: 10,
      nextValue: 'remote update',
      currentContent: 'previous',
      suppressedRemoteByFile: suppressed
    }),
    false
  );
  // Also blocked when nextValue === currentContent after React state updates
  assert.equal(
    shouldEmitLocalCodeChange({
      fileId: 10,
      nextValue: 'remote update',
      currentContent: 'remote update'
    }),
    false
  );
  // Genuine local edit emits outbound change
  assert.equal(
    shouldEmitLocalCodeChange({
      fileId: 10,
      nextValue: 'remote update + local char',
      currentContent: 'remote update'
    }),
    true
  );
});
