import React, { useRef, useEffect } from 'react';
import Editor from '@monaco-editor/react';
import { useEditor } from '../context/EditorContext';
import { bindMonacoEditorHandlers } from '../utils/monacoBindings';
import { applyRemoteCursorDecorations } from '../utils/remoteCursors';
import { shouldEmitLocalCodeChange } from '../utils/codeSync';
import { X, Save, Circle, Code2 } from 'lucide-react';

export const CodeEditor = ({
  onCodeChange,
  onCursorPositionChange,
  remoteCursors = {},
  canSave = true,
  onSaveFile
}) => {
  const {
    files,
    openFiles,
    activeFileId,
    activeFile,
    setActiveFileId,
    closeFile,
    updateFileContentLocal,
    saveFile,
    unsavedChanges,
    fontSize
  } = useEditor();

  const resolvedSaveFile = onSaveFile || saveFile;

  const editorRef = useRef(null);
  const monacoRef = useRef(null);
  const activeFileIdRef = useRef(activeFileId);
  const saveFileRef = useRef(canSave ? resolvedSaveFile : null);
  const onCursorPositionChangeRef = useRef(onCursorPositionChange);
  const remoteCursorsRef = useRef(remoteCursors);
  const decorationIdsRef = useRef([]);
  const monacoCleanupRef = useRef(null);
  const layoutTimeoutRef = useRef(null);

  useEffect(() => {
    activeFileIdRef.current = activeFileId;
  }, [activeFileId]);

  useEffect(() => {
    saveFileRef.current = canSave ? resolvedSaveFile : null;
  }, [canSave, resolvedSaveFile]);

  useEffect(() => {
    onCursorPositionChangeRef.current = onCursorPositionChange;
  }, [onCursorPositionChange]);

  useEffect(() => {
    remoteCursorsRef.current = remoteCursors;
  }, [remoteCursors]);

  const clearRemoteCursorDecorations = () => {
    if (editorRef.current && decorationIdsRef.current.length > 0 && typeof editorRef.current.deltaDecorations === 'function') {
      decorationIdsRef.current = editorRef.current.deltaDecorations(decorationIdsRef.current, []);
    } else {
      decorationIdsRef.current = [];
    }
  };

  const disposeMonacoBindings = () => {
    if (layoutTimeoutRef.current) {
      clearTimeout(layoutTimeoutRef.current);
      layoutTimeoutRef.current = null;
    }
    clearRemoteCursorDecorations();
    if (monacoCleanupRef.current) {
      monacoCleanupRef.current();
      monacoCleanupRef.current = null;
    }
  };

  useEffect(() => {
    return () => {
      disposeMonacoBindings();
      editorRef.current = null;
      monacoRef.current = null;
    };
  }, []);

  useEffect(() => {
    if (openFiles.length === 0 || !activeFile) {
      disposeMonacoBindings();
      editorRef.current = null;
      monacoRef.current = null;
    }
  }, [openFiles.length, activeFile]);

  useEffect(() => {
    if (!editorRef.current || !monacoRef.current || !activeFileId) {
      return;
    }
    decorationIdsRef.current = applyRemoteCursorDecorations({
      editor: editorRef.current,
      monaco: monacoRef.current,
      previousDecorationIds: decorationIdsRef.current,
      remoteCursors,
      activeFileId
    });
  }, [remoteCursors, activeFileId, activeFile?.content]);

  const handleEditorDidMount = (editor, monaco) => {
    disposeMonacoBindings();
    editorRef.current = editor;
    monacoRef.current = monaco;

    // Define custom Dark Purple IDE theme for Monaco
    monaco.editor.defineTheme('codecollab-purple', {
      base: 'vs-dark',
      inherit: true,
      rules: [
        { token: 'comment', foreground: '7A6B94', fontStyle: 'italic' },
        { token: 'keyword', foreground: 'C084FC', fontStyle: 'bold' },
        { token: 'string', foreground: '34D399' },
        { token: 'number', foreground: 'FBBF24' },
        { token: 'type', foreground: '60A5FA' },
        { token: 'function', foreground: 'A78BFA' },
        { token: 'variable', foreground: 'F5F3FF' }
      ],
      colors: {
        'editor.background': '#120D1F',
        'editor.foreground': '#F5F3FF',
        'editor.lineHighlightBackground': '#1A132C',
        'editorLineNumber.foreground': '#584373',
        'editorLineNumber.activeForeground': '#C084FC',
        'editorCursor.foreground': '#C084FC',
        'editorIndentGuide.background': '#231838',
        'editorIndentGuide.activeBackground': '#4C3575',
        'editor.selectionBackground': '#432970'
      }
    });

    monaco.editor.setTheme('codecollab-purple');

    // Bind Ctrl/Cmd+S and cursor tracking using always-fresh refs
    monacoCleanupRef.current = bindMonacoEditorHandlers({
      editor,
      monaco,
      activeFileIdRef,
      saveFileRef,
      onCursorPositionChangeRef
    });

    if (activeFileIdRef.current) {
      decorationIdsRef.current = applyRemoteCursorDecorations({
        editor,
        monaco,
        previousDecorationIds: decorationIdsRef.current,
        remoteCursors: remoteCursorsRef.current,
        activeFileId: activeFileIdRef.current
      });
    }

    // Ensure layout is recalculated
    layoutTimeoutRef.current = setTimeout(() => {
      layoutTimeoutRef.current = null;
      editor.layout();
    }, 50);
  };

  // Re-trigger layout on window resize
  useEffect(() => {
    const handleResize = () => {
      if (editorRef.current) {
        editorRef.current.layout();
      }
    };
    window.addEventListener('resize', handleResize);
    return () => window.removeEventListener('resize', handleResize);
  }, []);

  const handleChange = (value) => {
    if (!activeFileId) {
      return;
    }
    const normalizedValue = value ?? '';
    if (!shouldEmitLocalCodeChange({
      fileId: activeFileId,
      nextValue: normalizedValue,
      currentContent: activeFile?.content
    })) {
      return;
    }
    updateFileContentLocal(activeFileId, normalizedValue, { markDirty: canSave });
    if (onCodeChange) {
      onCodeChange(activeFileId, normalizedValue);
    }
  };

  const getMonacoLanguage = (lang, fileName = '') => {
    const ext = fileName?.split('.').pop()?.toLowerCase();
    const candidate = (lang || ext || '').toLowerCase();

    switch (candidate) {
      case 'java':
        return 'java';
      case 'python':
      case 'py':
        return 'python';
      case 'cpp':
      case 'cc':
      case 'cxx':
      case 'hpp':
        return 'cpp';
      case 'c':
      case 'h':
        return 'c';
      case 'csharp':
      case 'cs':
        return 'csharp';
      case 'go':
        return 'go';
      case 'rust':
      case 'rs':
        return 'rust';
      case 'php':
        return 'php';
      case 'ruby':
      case 'rb':
        return 'ruby';
      case 'javascript':
      case 'js':
      case 'mjs':
      case 'cjs':
      case 'jsx':
        return 'javascript';
      case 'typescript':
      case 'ts':
      case 'tsx':
        return 'typescript';
      case 'html':
      case 'htm':
        return 'html';
      case 'css':
        return 'css';
      case 'scss':
      case 'sass':
        return 'scss';
      case 'json':
        return 'json';
      case 'xml':
        return 'xml';
      case 'yaml':
      case 'yml':
        return 'yaml';
      case 'toml':
        return 'ini';
      case 'markdown':
      case 'md':
        return 'markdown';
      case 'sql':
        return 'sql';
      default:
        return 'plaintext';
    }
  };

  if (openFiles.length === 0 || !activeFile) {
    return (
      <div
        className="d-flex flex-column align-items-center justify-content-center h-100 w-100 p-4 user-select-none"
        style={{ backgroundColor: 'var(--bg-editor)' }}
      >
        <div className="brand-icon-box mb-3" style={{ width: 56, height: 56, borderRadius: 14, opacity: 0.8 }}>
          <Code2 size={32} />
        </div>
        <h5 className="text-white fw-bold mb-2">No File Open</h5>
        <p className="small mb-3 text-center" style={{ color: 'var(--text-secondary)', maxWidth: '420px' }}>
          Select a file from the explorer on the left or click <strong>New File</strong> to start coding.
        </p>
        <div
          className="badge p-2 px-3 font-mono"
          style={{ backgroundColor: 'var(--bg-input)', border: '1px solid var(--border-color)', color: 'var(--secondary-purple)' }}
        >
          Shortcut: Press <kbd className="bg-dark text-white px-1 rounded">Ctrl + S</kbd> to save
        </div>
      </div>
    );
  }

  return (
    <div className="ide-monaco-container">
      {/* File Tabs Bar */}
      <div className="ide-tabs-bar">
        {openFiles.map((fId) => {
          const file = files.find((f) => f.id === fId);
          if (!file) return null;
          const isActive = file.id === activeFileId;
          const isUnsaved = unsavedChanges[file.id];

          return (
            <div
              key={file.id}
              className={`ide-tab ${isActive ? 'active' : ''}`}
              onClick={() => setActiveFileId(file.id)}
            >
              <span>{file.fileName}</span>
              {isUnsaved ? (
                <span
                  className="p-1 cursor-pointer text-warning"
                  title="Unsaved changes"
                  onClick={(e) => {
                    e.stopPropagation();
                    closeFile(file.id);
                  }}
                >
                  <Circle size={8} fill="#f59e0b" />
                </span>
              ) : (
                <span
                  className="close-icon p-1 cursor-pointer"
                  title="Close file"
                  onClick={(e) => {
                    e.stopPropagation();
                    closeFile(file.id);
                  }}
                >
                  <X size={12} />
                </span>
              )}
            </div>
          );
        })}

        {/* Editor Info Badge on Right */}
        <div className="ms-auto d-flex align-items-center gap-2 pe-3">
          <span
            className="badge font-mono"
            style={{
              backgroundColor: 'var(--bg-input)',
              border: '1px solid var(--border-color)',
              color: 'var(--accent-purple)',
              fontSize: '0.7rem'
            }}
          >
            {activeFile.language?.toUpperCase() || 'TEXT'}
          </span>
          {canSave ? (
            <button
              className={`btn btn-sm ${unsavedChanges[activeFile.id] ? 'btn-purple-gradient' : 'btn-outline-purple'} py-0 px-2 d-flex align-items-center gap-1`}
              style={{ fontSize: '0.75rem' }}
              onClick={() => resolvedSaveFile?.(activeFile.id)}
              title="Save file (Ctrl+S)"
            >
              <Save size={12} /> Save
            </button>
          ) : (
            <span
              className="badge font-mono"
              style={{
                backgroundColor: 'var(--bg-input)',
                border: '1px solid var(--border-color)',
                color: 'var(--text-secondary)',
                fontSize: '0.68rem'
              }}
              title="Only the project owner can persist file changes"
            >
              READ-ONLY
            </span>
          )}
        </div>
      </div>

      {/* Monaco Editor Component: Takes all remaining vertical & horizontal space */}
      <div
        className="flex-1 w-100 position-relative"
        style={{
          minHeight: 0,
          height: 'calc(100% - 38px)',
          overflow: 'hidden'
        }}
      >
        <Editor
          height="100%"
          width="100%"
          language={getMonacoLanguage(activeFile.language, activeFile.fileName)}
          value={activeFile.content || ''}
          theme="codecollab-purple"
          onChange={handleChange}
          onMount={handleEditorDidMount}
          options={{
            fontSize: fontSize || 14,
            fontFamily: "'Fira Code', 'Cascadia Code', Consolas, 'Courier New', monospace",
            fontLigatures: true,
            minimap: { enabled: true, side: 'right' },
            scrollBeyondLastLine: false,
            automaticLayout: true,
            tabSize: 4,
            lineNumbers: 'on',
            wordWrap: 'on',
            renderLineHighlight: 'all',
            bracketPairColorization: { enabled: true },
            formatOnPaste: true,
            cursorBlinking: 'smooth',
            cursorSmoothCaretAnimation: 'on',
            smoothScrolling: true,
            padding: { top: 10, bottom: 10 }
          }}
        />
      </div>
    </div>
  );
};
