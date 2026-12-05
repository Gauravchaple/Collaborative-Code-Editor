import test from 'node:test';
import assert from 'node:assert/strict';

import { bindMonacoEditorHandlers } from '../src/utils/monacoBindings.js';

function createFakeMonacoHarness(initialContent = 'initial content') {
  let content = initialContent;
  let actionHandler = null;
  let cursorListener = null;
  let actionDisposed = false;
  let cursorDisposed = false;

  const monaco = {
    KeyMod: { CtrlCmd: 2048 },
    KeyCode: { KeyS: 49 }
  };

  const editor = {
    getValue() {
      return content;
    },
    setValue(next) {
      content = next;
    },
    addAction(descriptor) {
      actionDisposed = false;
      actionHandler = descriptor;
      return {
        dispose() {
          actionDisposed = true;
          actionHandler = null;
        }
      };
    },
    onDidChangeCursorPosition(cb) {
      cursorDisposed = false;
      cursorListener = cb;
      return {
        dispose() {
          cursorDisposed = true;
          cursorListener = null;
        }
      };
    },
    triggerSaveShortcut() {
      actionHandler?.run?.();
    },
    triggerCursorMove(lineNumber, column) {
      cursorListener?.({ position: { lineNumber, column } });
    },
    get isActionDisposed() {
      return actionDisposed;
    },
    get isCursorDisposed() {
      return cursorDisposed;
    }
  };

  return { editor, monaco };
}

test('Stage 6.2 - Switching files and pressing Ctrl+S saves newly active file with latest editor content', () => {
  const { editor, monaco } = createFakeMonacoHarness('const a = 1;');
  const savedCalls = [];

  const activeFileIdRef = { current: 101 };
  const saveFileRef = {
    current: (fileId, latestContent) => {
      savedCalls.push({ version: 'v1', fileId, latestContent });
    }
  };
  const onCursorPositionChangeRef = { current: () => {} };

  const cleanup = bindMonacoEditorHandlers({
    editor,
    monaco,
    activeFileIdRef,
    saveFileRef,
    onCursorPositionChangeRef
  });

  // Initial save on file 101
  editor.triggerSaveShortcut();
  assert.deepEqual(savedCalls, [{ version: 'v1', fileId: 101, latestContent: 'const a = 1;' }]);

  // Switch tab to file 202 and type updated content in Monaco
  activeFileIdRef.current = 202;
  editor.setValue('print("updated file 202")');

  editor.triggerSaveShortcut();
  assert.equal(savedCalls.length, 2);
  assert.deepEqual(savedCalls[1], {
    version: 'v1',
    fileId: 202,
    latestContent: 'print("updated file 202")'
  });

  cleanup();
});

test('Stage 6.2 - Cursor tracking after switching files uses latest activeFileId and updated callback after rerender', () => {
  const { editor, monaco } = createFakeMonacoHarness();
  const cursorEvents = [];
  const saveEvents = [];

  const activeFileIdRef = { current: 10 };
  const saveFileRef = {
    current: (fileId, latestContent) => saveEvents.push({ handler: 'initial', fileId, latestContent })
  };
  const onCursorPositionChangeRef = {
    current: (payload) => cursorEvents.push({ handler: 'initial', ...payload })
  };

  const cleanup = bindMonacoEditorHandlers({
    editor,
    monaco,
    activeFileIdRef,
    saveFileRef,
    onCursorPositionChangeRef
  });

  editor.triggerCursorMove(3, 5);
  assert.deepEqual(cursorEvents[0], { handler: 'initial', lineNumber: 3, column: 5, fileId: 10 });

  // Simulate React rerender updating activeFileId, saveFile, and onCursorPositionChange
  activeFileIdRef.current = 25;
  saveFileRef.current = (fileId, latestContent) =>
    saveEvents.push({ handler: 'rerendered', fileId, latestContent });
  onCursorPositionChangeRef.current = (payload) =>
    cursorEvents.push({ handler: 'rerendered', ...payload });

  editor.setValue('int main() { return 0; }');
  editor.triggerSaveShortcut();
  editor.triggerCursorMove(12, 18);

  assert.deepEqual(saveEvents, [{
    handler: 'rerendered',
    fileId: 25,
    latestContent: 'int main() { return 0; }'
  }]);
  assert.deepEqual(cursorEvents[1], {
    handler: 'rerendered',
    lineNumber: 12,
    column: 18,
    fileId: 25
  });

  cleanup();
});

test('Stage 6.2 - Cleanup disposes Monaco save action and cursor listener cleanly without firing when activeFileId is null', () => {
  const { editor, monaco } = createFakeMonacoHarness('hello');
  let saveCount = 0;
  let cursorCount = 0;

  const activeFileIdRef = { current: null };
  const saveFileRef = { current: () => { saveCount += 1; } };
  const onCursorPositionChangeRef = { current: () => { cursorCount += 1; } };

  const cleanup = bindMonacoEditorHandlers({
    editor,
    monaco,
    activeFileIdRef,
    saveFileRef,
    onCursorPositionChangeRef
  });

  // No-op when activeFileId is null
  editor.triggerSaveShortcut();
  editor.triggerCursorMove(1, 1);
  assert.equal(saveCount, 0);
  assert.equal(cursorCount, 0);

  cleanup();
  assert.equal(editor.isActionDisposed, true);
  assert.equal(editor.isCursorDisposed, true);

  // Subsequent triggers after cleanup must not invoke handlers (even if activeFileId changes)
  activeFileIdRef.current = 99;
  editor.triggerSaveShortcut();
  editor.triggerCursorMove(2, 2);
  assert.equal(saveCount, 0);
  assert.equal(cursorCount, 0);
});
