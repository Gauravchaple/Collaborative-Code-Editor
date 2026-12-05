/**
 * Binds Monaco editor Ctrl/Cmd+S save and cursor-tracking handlers using React refs
 * so handlers always observe the latest activeFileId, saveFile, and cursor callbacks
 * across tab switches and component rerenders, and returns a cleanup disposer.
 */
export function bindMonacoEditorHandlers({
  editor,
  monaco,
  activeFileIdRef,
  saveFileRef,
  onCursorPositionChangeRef
}) {
  if (!editor || !monaco) {
    return () => {};
  }

  const disposables = [];
  const keybinding = monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS;

  const invokeSave = () => {
    const currentFileId = activeFileIdRef?.current;
    if (!currentFileId) {
      return;
    }
    const latestContent = typeof editor.getValue === 'function' ? editor.getValue() : undefined;
    saveFileRef?.current?.(currentFileId, latestContent);
  };

  if (typeof editor.addAction === 'function') {
    const actionDisposable = editor.addAction({
      id: 'codecollab.saveActiveFile',
      label: 'Save Active File',
      keybindings: [keybinding],
      run: invokeSave
    });
    if (actionDisposable && typeof actionDisposable.dispose === 'function') {
      disposables.push(actionDisposable);
    }
  } else if (typeof editor.addCommand === 'function') {
    editor.addCommand(keybinding, invokeSave);
  }

  if (typeof editor.onDidChangeCursorPosition === 'function') {
    const cursorDisposable = editor.onDidChangeCursorPosition((e) => {
      const currentFileId = activeFileIdRef?.current;
      const handler = onCursorPositionChangeRef?.current;
      if (handler && currentFileId && e?.position) {
        handler({
          lineNumber: e.position.lineNumber,
          column: e.position.column,
          fileId: currentFileId
        });
      }
    });
    if (cursorDisposable && typeof cursorDisposable.dispose === 'function') {
      disposables.push(cursorDisposable);
    }
  }

  let disposed = false;
  return () => {
    if (disposed) {
      return;
    }
    disposed = true;
    disposables.forEach((d) => {
      try {
        d?.dispose?.();
      } catch {
        // Ignore Monaco disposal error on teardown
      }
    });
  };
}
