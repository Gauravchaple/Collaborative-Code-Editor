import React, { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useEditor } from '../context/EditorContext';
import { projectService } from '../services/projectService';
import { fileService } from '../services/fileService';
import { executionService } from '../services/executionService';
import { roomService } from '../services/roomService';
import { websocketService } from '../services/websocketService';
import { normalizeRoomCode } from '../utils/roomCode';
import {
  exitRoomSession,
  formatRoomError,
  formatSafeAuthErrorDetail,
  handleBackExitDecision,
  loadWorkspaceData,
  performAuthErrorRedirect
} from '../utils/roomLifecycle';
import {
  createCursorThrottle,
  pruneDisconnectedCursors,
  upsertRemoteCursor
} from '../utils/remoteCursors';
import {
  applyIncomingCodeSync,
  createCodeSyncDebouncer,
  getWorkspacePermissions,
  shouldMarkRemoteSyncDirty
} from '../utils/codeSync';

import { FileTree } from '../components/FileTree';
import { CodeEditor } from '../components/CodeEditor';
import { TerminalPanel } from '../components/TerminalPanel';
import { CollaborationPanel } from '../components/CollaborationPanel';
import { CreateFileModal } from '../components/CreateFileModal';
import { CreateFolderModal } from '../components/CreateFolderModal';
import { ShareModal } from '../components/ShareModal';

import {
  Code2,
  Play,
  Save,
  Share2,
  Users,
  ArrowLeft,
  PanelLeft,
  Video
} from 'lucide-react';
import { toast } from 'react-toastify';
import { useWebRTC } from '../hooks/useWebRTC';
import { CallPanel, IncomingCallNotification } from '../components/collaboration';

export const EditorPage = () => {
  const { projectId, roomCode: paramRoomCode } = useParams();
  const { user, logout } = useAuth();
  const navigate = useNavigate();

  const {
    project,
    setProject,
    files,
    setFiles,
    activeFileId,
    activeFile,
    openFile,
    closeFile,
    saveFile,
    updateFileContentLocal,
    unsavedChanges
  } = useEditor();

  const [loading, setLoading] = useState(true);
  const [roomCode, setRoomCode] = useState(() => normalizeRoomCode(paramRoomCode));
  const [isRoomJoined, setIsRoomJoined] = useState(false);
  const [showCollabPanel, setShowCollabPanel] = useState(false);
  const [collabTab, setCollabTab] = useState('chat');
  const [isCallFloating, setIsCallFloating] = useState(false);
  const [showCreateFileModal, setShowCreateFileModal] = useState(false);
  const [showCreateFolderModal, setShowCreateFolderModal] = useState(false);
  const [targetFolder, setTargetFolder] = useState('/');
  const [showShareModal, setShowShareModal] = useState(false);
  const [creatingFile, setCreatingFile] = useState(false);
  const [creatingFolder, setCreatingFolder] = useState(false);

  const joinDedupRef = useRef(new Map());
  const leavingRoomRef = useRef(false);
  const hasExitedRoomRef = useRef(false);
  const authRedirectedRef = useRef(false);
  const roomCodeRef = useRef('');
  const userRef = useRef(user);
  const logoutRef = useRef(logout);
  const navigateRef = useRef(navigate);
  const webrtcRef = useRef(null);
  const cursorThrottleRef = useRef(null);
  const codeSyncDebouncerRef = useRef(null);
  const lastRemoteSeqByFileRef = useRef(new Map());
  const lastRemoteContentByFileRef = useRef(new Map());
  const filesRef = useRef(files);
  const projectRef = useRef(project);

  // Collaboration state
  const [collaborators, setCollaborators] = useState([]);
  const [chatMessages, setChatMessages] = useState([]);
  const [remoteCursors, setRemoteCursors] = useState({});
  const [isWsConnected, setIsWsConnected] = useState(false);
  const [wsConnectionStatus, setWsConnectionStatus] = useState('disconnected');
  const [wsReconnectNonce, setWsReconnectNonce] = useState(0);

  const currentUserId = user?.id ?? user?.userId ?? null;
  const { canSaveFiles, canManageFiles } = getWorkspacePermissions(project, user);

  // WebRTC Video/Audio calling hook (gated until HTTP room membership succeeds)
  const webrtc = useWebRTC({ roomCode, currentUser: user, isRoomJoined, isWsConnected });
  webrtcRef.current = webrtc;
  roomCodeRef.current = roomCode;
  userRef.current = user;
  logoutRef.current = logout;
  navigateRef.current = navigate;
  filesRef.current = files;
  projectRef.current = project;

  // Layout & Resizing state
  const [isSidebarOpen, setIsSidebarOpen] = useState(true);
  const [consoleHeight, setConsoleHeight] = useState(200);
  const [isConsoleCollapsed, setIsConsoleCollapsed] = useState(false);
  const [isDraggingConsole, setIsDraggingConsole] = useState(false);

  // Execution state
  const [isRunning, setIsRunning] = useState(false);
  const [stdin, setStdin] = useState('');
  const [terminalOutput, setTerminalOutput] = useState('');
  const [terminalError, setTerminalError] = useState('');
  const [executionStatus, setExecutionStatus] = useState('');
  const [executionTime, setExecutionTime] = useState(0);

  // Load project or room details and establish HTTP room membership before WebSocket connect
  useEffect(() => {
    let isMounted = true;

    const loadData = async () => {
      setLoading(true);
      setIsRoomJoined(false);
      hasExitedRoomRef.current = false;

      try {
        const workspace = await loadWorkspaceData({
          projectId,
          paramRoomCode,
          roomApi: roomService,
          projectApi: projectService,
          fileApi: fileService,
          joinDedupMap: joinDedupRef.current
        });

        if (workspace.roomError) {
          console.warn(
            'Could not initialize and join collaboration room:',
            workspace.roomError?.response?.status || workspace.roomError?.message
          );
          toast.warn(formatRoomError(workspace.roomError, 'Could not join collaboration room automatically.'));
        }

        if (isMounted) {
          if (workspace.project) {
            setProject(workspace.project);
          }
          setFiles(workspace.files);
          if (workspace.files.length > 0) {
            openFile(workspace.files[0]);
          }
          if (workspace.joinedRoomCode) {
            setRoomCode(workspace.joinedRoomCode);
            setIsRoomJoined(true);
          }
        }
      } catch (err) {
        toast.error(formatRoomError(err, 'Failed to load collaboration workspace'));
        navigate('/dashboard');
      } finally {
        if (isMounted) setLoading(false);
      }
    };

    loadData();

    return () => {
      isMounted = false;
    };
  }, [projectId, paramRoomCode]);

  // Connect to WebSocket room only after HTTP membership is confirmed
  useEffect(() => {
    const activeUser = userRef.current;
    if (!isRoomJoined || !roomCode || !activeUser || !currentUserId) {
      setIsWsConnected(false);
      setWsConnectionStatus('disconnected');
      return;
    }

    setWsConnectionStatus('connecting');
    websocketService.connect(roomCode, activeUser, {
      ensureMembership: (targetCode) => roomService.verifyMembership(targetCode),
      onConnected: () => {
        setIsWsConnected(true);
        setWsConnectionStatus('connected');
      },
      onDisconnected: () => {
        setIsWsConnected(false);
        setWsConnectionStatus('disconnected');
        setRemoteCursors({});
      },
      onChatMessage: (msg) => {
        setChatMessages((prev) => [...prev, msg]);
      },
      onCodeSync: (msg) => {
        const latestUser = userRef.current;
        const result = applyIncomingCodeSync({
          msg,
          currentUser: latestUser,
          currentFiles: filesRef.current,
          lastSequenceByFile: lastRemoteSeqByFileRef.current,
          lastContentByFile: lastRemoteContentByFileRef.current
        });
        if (result.applied) {
          updateFileContentLocal(result.fileId, result.content, {
            markDirty: shouldMarkRemoteSyncDirty(projectRef.current, latestUser)
          });
        }
      },
      onCursorMove: (msg) => {
        setRemoteCursors((prev) => upsertRemoteCursor(prev, msg, userRef.current));
      },
      onPresenceUpdate: (presenceList) => {
        setCollaborators(presenceList);
        setRemoteCursors((prev) => pruneDisconnectedCursors(prev, presenceList));
      },
      onAuthError: (msg) => {
        const redirected = performAuthErrorRedirect({
          authRedirectedRef,
          isInCall: Boolean(webrtcRef.current?.isInCall),
          leaveCall: () => webrtcRef.current?.leaveCall({ silent: true }),
          clearState: () => {
            setIsWsConnected(false);
            setWsConnectionStatus('disconnected');
            setIsRoomJoined(false);
            setRemoteCursors({});
            setRoomCode('');
          },
          logout: () => logoutRef.current?.(),
          navigate: (path, opts) => navigateRef.current?.(path, opts)
        });
        if (redirected) {
          toast.error(msg || 'WebSocket authentication failed. Please log in again.');
        }
      },
      onTransportError: (msg) => {
        setIsWsConnected(false);
        setWsConnectionStatus('disconnected');
        toast.error(msg || 'Could not reach the collaboration server. Please check your connection.');
      },
      onMembershipError: (msg) => {
        toast.error(msg || 'Collaboration room access was revoked.');
        setIsWsConnected(false);
        setWsConnectionStatus('disconnected');
        setIsRoomJoined(false);
        setCollaborators([]);
        setRemoteCursors({});
        if (webrtcRef.current?.isInCall) {
          webrtcRef.current.leaveCall({ silent: true });
        }
        setRoomCode('');
        navigateRef.current?.('/dashboard');
      }
    });

    return () => {
      codeSyncDebouncerRef.current?.flushAll();
      websocketService.disconnect(roomCode, userRef.current);
      setIsWsConnected(false);
      setWsConnectionStatus('disconnected');
    };
  }, [roomCode, isRoomJoined, currentUserId, wsReconnectNonce]);

  // Clean up WebSocket & call participation when browser tab/window unloads.
  // Intentionally does NOT revoke persistent HTTP room membership on pagehide because browsers fire
  // pagehide identically for page reloads and tab closes without distinguishing reload vs close,
  // and backend SessionDisconnectEvent cleans up this tab's STOMP subscriptions/presence/call safely.
  useEffect(() => {
    const handlePageHide = () => {
      codeSyncDebouncerRef.current?.flushAll();
      if (webrtcRef.current?.isInCall) {
        webrtcRef.current.leaveCall({ silent: true });
      }
      if (roomCodeRef.current) {
        websocketService.disconnect(roomCodeRef.current, userRef.current);
      }
    };

    window.addEventListener('pagehide', handlePageHide);
    return () => {
      window.removeEventListener('pagehide', handlePageHide);
    };
  }, []);

  // Handle Drag Resizing of Console
  const handleMouseDownResize = (e) => {
    e.preventDefault();
    setIsDraggingConsole(true);
  };

  useEffect(() => {
    if (!isDraggingConsole) return;

    const handleMouseMove = (e) => {
      const newHeight = window.innerHeight - e.clientY;
      if (newHeight >= 60 && newHeight <= window.innerHeight * 0.75) {
        setConsoleHeight(newHeight);
        if (isConsoleCollapsed) {
          setIsConsoleCollapsed(false);
        }
      }
    };

    const handleMouseUp = () => {
      setIsDraggingConsole(false);
    };

    window.addEventListener('mousemove', handleMouseMove);
    window.addEventListener('mouseup', handleMouseUp);

    return () => {
      window.removeEventListener('mousemove', handleMouseMove);
      window.removeEventListener('mouseup', handleMouseUp);
    };
  }, [isDraggingConsole, isConsoleCollapsed]);

  // Manage throttled outbound cursor publisher tied to active connected room session
  useEffect(() => {
    const activeUser = userRef.current;
    if (!roomCode || !activeUser || !currentUserId || !isWsConnected) {
      cursorThrottleRef.current?.cancel();
      cursorThrottleRef.current = null;
      return undefined;
    }

    const throttle = createCursorThrottle(({ fileId, lineNumber, column }) => {
      websocketService.sendCursorMove(roomCode, userRef.current, fileId, lineNumber, column);
    }, 80);
    cursorThrottleRef.current = throttle;

    return () => {
      throttle.cancel();
      if (cursorThrottleRef.current === throttle) {
        cursorThrottleRef.current = null;
      }
    };
  }, [roomCode, currentUserId, isWsConnected]);

  // Manage debounced outbound code publisher tied to active connected room session
  useEffect(() => {
    const activeUser = userRef.current;
    if (!roomCode || !activeUser || !currentUserId || !isWsConnected) {
      codeSyncDebouncerRef.current?.cancel();
      codeSyncDebouncerRef.current = null;
      return undefined;
    }

    const debouncer = createCodeSyncDebouncer(({ fileId, content, sequence }) => {
      websocketService.sendCodeSync(roomCode, userRef.current, fileId, content, sequence);
    }, 250);
    codeSyncDebouncerRef.current = debouncer;

    return () => {
      debouncer.flushAll();
      debouncer.cancel();
      if (codeSyncDebouncerRef.current === debouncer) {
        codeSyncDebouncerRef.current = null;
      }
    };
  }, [roomCode, currentUserId, isWsConnected]);

  // Save handler: flush pending debounced code sync before persisting owner changes
  const handleSaveFile = async (fileId, contentOverride) => {
    if (!fileId) {
      return;
    }
    if (!canSaveFiles) {
      toast.info('Read-only guest session: only the project owner can save file changes.');
      return;
    }
    codeSyncDebouncerRef.current?.flushFile(fileId);
    const latestFromState = filesRef.current?.find((f) => Number(f.id) === Number(fileId))?.content;
    const contentToSave = typeof contentOverride === 'string' ? contentOverride : latestFromState;
    return saveFile(fileId, contentToSave);
  };

  // Code change handler (debounced WebSocket broadcast)
  const handleCodeChange = (fileId, newContent) => {
    if (roomCode && user && isWsConnected) {
      codeSyncDebouncerRef.current?.schedule(fileId, newContent);
    }
  };

  // Cursor position handler (throttled outbound STOMP cursor updates)
  const handleCursorPositionChange = ({ lineNumber, column, fileId }) => {
    if (roomCode && user && isWsConnected) {
      cursorThrottleRef.current?.emit({ fileId, lineNumber, column });
    }
  };

  // Chat message send handler
  const handleSendMessage = (content) => {
    if (!content || !content.trim()) return;
    if (!roomCode) {
      toast.warn('Collaboration room code is not initialized yet.');
      return;
    }
    if (!user) {
      toast.error('You must be logged in to chat.');
      return;
    }
    const sent = websocketService.sendChatMessage(roomCode, user, content.trim());
    if (!sent) {
      toast.warn('Could not deliver chat message. Please verify network connection.');
    }
  };

  // Leave collaboration room handler (coordinated call teardown -> STOMP disconnect -> HTTP leave)
  const handleLeaveRoom = async () => {
    if (!roomCode) {
      toast.info('You are not currently in an active collaboration room.');
      return;
    }
    if (leavingRoomRef.current || hasExitedRoomRef.current) {
      return;
    }

    const isGuest = Boolean(paramRoomCode);
    const confirmMessage = isGuest
      ? `Are you sure you want to leave collaboration room "${roomCode}" and return to your Dashboard?`
      : `Are you sure you want to leave collaboration room "${roomCode}"? Other collaborators will be notified.`;

    if (!window.confirm(confirmMessage)) {
      return;
    }

    leavingRoomRef.current = true;
    const leavingCode = roomCode;
    try {
      hasExitedRoomRef.current = true;
      setIsCallFloating(false);
      const exitResult = await exitRoomSession({
        roomCode: leavingCode,
        user,
        beforeWsDisconnect: () => {
          codeSyncDebouncerRef.current?.flushAll();
        },
        webrtcLeave: () => {
          if (webrtc.isInCall) {
            webrtc.leaveCall();
          }
        },
        wsDisconnect: (code, currentUser) => websocketService.disconnect(code, currentUser),
        leaveRoomApi: (code) => roomService.leaveRoom(code),
        joinDedupMap: joinDedupRef.current
      });
      setIsWsConnected(false);
      setWsConnectionStatus('disconnected');

      if (!exitResult.left) {
        hasExitedRoomRef.current = false;
        setWsReconnectNonce((n) => n + 1);
        toast.error(
          formatRoomError(
            exitResult.error,
            'Could not confirm leaving room on server. Persistent membership may still be active — please retry.'
          )
        );
        return;
      }

      setIsRoomJoined(false);
      setCollaborators([]);
      setRemoteCursors({});
      lastRemoteSeqByFileRef.current.clear();
      lastRemoteContentByFileRef.current.clear();
      setChatMessages([]);
      setShowCollabPanel(false);
      setRoomCode('');

      toast.info(`Left collaboration session (${leavingCode})`);

      if (isGuest) {
        navigate('/dashboard');
      }
    } catch (err) {
      hasExitedRoomRef.current = false;
      console.error('Error leaving collaboration room:', formatSafeAuthErrorDetail(err));
    } finally {
      leavingRoomRef.current = false;
    }
  };

  const handleBackToDashboard = async () => {
    if (roomCode && isRoomJoined && !hasExitedRoomRef.current && !leavingRoomRef.current) {
      leavingRoomRef.current = true;
      hasExitedRoomRef.current = true;
      try {
        const exitResult = await exitRoomSession({
          roomCode,
          user,
          beforeWsDisconnect: () => {
            codeSyncDebouncerRef.current?.flushAll();
          },
          webrtcLeave: () => {
            if (webrtc.isInCall) {
              webrtc.leaveCall();
            }
          },
          wsDisconnect: (code, currentUser) => websocketService.disconnect(code, currentUser),
          leaveRoomApi: (code) => roomService.leaveRoom(code),
          joinDedupMap: joinDedupRef.current
        });
        setIsWsConnected(false);
        setWsConnectionStatus('disconnected');

        if (!exitResult.left) {
          hasExitedRoomRef.current = false;
          const decision = handleBackExitDecision({
            exitResult,
            confirmForceLeave: (msg) =>
              window.confirm(
                `${msg}\n\nReturn to dashboard anyway? Your server room membership may remain active until it expires or is left later.`
              ),
            formatError: formatRoomError
          });
          toast.error(decision.warningMessage);
          if (!decision.shouldNavigate) {
            setWsReconnectNonce((n) => n + 1);
            return;
          }
          navigate('/dashboard');
          return;
        }
        setIsRoomJoined(false);
      } finally {
        leavingRoomRef.current = false;
      }
    }
    navigate('/dashboard');
  };

  // Run code handler (auto-expands console)
  const handleRunCode = async () => {
    if (!activeFile) {
      toast.warn('Please open a file to execute');
      return;
    }

    // Auto expand console when user runs code
    if (isConsoleCollapsed) {
      setIsConsoleCollapsed(false);
    }

    const lang = activeFile.language?.toLowerCase();
    const supportedLangs = ['java', 'python', 'cpp'];

    if (!supportedLangs.includes(lang)) {
      toast.info(`Isolated execution supports Java, Python, and C++. "${activeFile.fileName}" is ${lang || 'plaintext'}.`);
    }

    setIsRunning(true);
    setTerminalOutput('');
    setTerminalError('');
    setExecutionStatus('RUNNING');

    try {
      const res = await executionService.runCode(
        lang || 'plaintext',
        activeFile.content,
        stdin,
        activeFile.fileName
      );

      if (res.success && res.data) {
        const result = res.data;
        setTerminalOutput(result.stdout || '');
        setTerminalError(result.stderr || '');
        setExecutionStatus(result.status);
        setExecutionTime(result.executionTimeMs || 0);

        if (result.status === 'SUCCESS') {
          toast.success(`Executed in ${result.executionTimeMs} ms`);
        } else if (result.status === 'DOCKER_UNAVAILABLE') {
          toast.info('Docker execution info in console');
        } else {
          toast.warn(`Execution ended with ${result.status}`);
        }
      }
    } catch (err) {
      const errMsg = err.response?.data?.message || err.message || 'Execution error';
      setTerminalError(errMsg);
      setExecutionStatus('ERROR');
      toast.error('Execution failed: ' + errMsg);
    } finally {
      setIsRunning(false);
    }
  };

  // Create folder (owner-only)
  const handleCreateFolder = async (folderName, parentFolder = '/') => {
    if (!canManageFiles) {
      toast.info('Read-only guest session: only the project owner can create folders.');
      return;
    }
    setCreatingFolder(true);
    try {
      const currentProjId = project?.id || projectId;
      const res = await fileService.createFile(currentProjId, folderName, 'folder', '', parentFolder, true);
      if (res.success && res.data) {
        const filesRes = await fileService.getProjectFiles(currentProjId);
        if (filesRes.success) {
          setFiles(filesRes.data);
        }
        setShowCreateFolderModal(false);
        toast.success(`Created folder ${folderName}`);
      }
    } catch (err) {
      toast.error('Failed to create folder: ' + (err.response?.data?.message || err.message));
    } finally {
      setCreatingFolder(false);
    }
  };

  // Create file (owner-only)
  const handleCreateFile = async (fileName, language, targetDir = '/', boilerplate = '') => {
    if (!canManageFiles) {
      toast.info('Read-only guest session: only the project owner can create files.');
      return;
    }
    setCreatingFile(true);
    try {
      const currentProjId = project?.id || projectId;
      const res = await fileService.createFile(currentProjId, fileName, language, boilerplate, targetDir, false);
      if (res.success && res.data) {
        const filesRes = await fileService.getProjectFiles(currentProjId);
        if (filesRes.success) {
          setFiles(filesRes.data);
        }
        openFile(res.data);
        setShowCreateFileModal(false);
        toast.success(`Created file ${fileName}`);
      }
    } catch (err) {
      toast.error('Failed to create file: ' + (err.response?.data?.message || err.message));
    } finally {
      setCreatingFile(false);
    }
  };

  // Rename file or folder (owner-only)
  const handleRenameFile = async (fileId, newFileName) => {
    if (!canManageFiles) {
      toast.info('Read-only guest session: only the project owner can rename items.');
      return;
    }
    try {
      const res = await fileService.renameFile(fileId, newFileName);
      if (res.success && res.data) {
        const currentProjId = project?.id || projectId;
        const filesRes = await fileService.getProjectFiles(currentProjId);
        if (filesRes.success) {
          setFiles(filesRes.data);
        }
        toast.success(`Renamed to ${newFileName}`);
      }
    } catch (err) {
      toast.error('Failed to rename item: ' + (err.response?.data?.message || err.message));
    }
  };

  // Move file or folder (owner-only)
  const handleMoveFile = async (fileId, targetDirectory) => {
    if (!canManageFiles) {
      toast.info('Read-only guest session: only the project owner can move items.');
      return;
    }
    try {
      const res = await fileService.moveFile(fileId, targetDirectory);
      if (res.success && res.data) {
        const currentProjId = project?.id || projectId;
        const filesRes = await fileService.getProjectFiles(currentProjId);
        if (filesRes.success) {
          setFiles(filesRes.data);
        }
        toast.success(`Moved ${res.data.fileName} to ${targetDirectory || '/'}`);
      }
    } catch (err) {
      toast.error('Failed to move item: ' + (err.response?.data?.message || err.message));
    }
  };

  // Delete file or folder (owner-only)
  const handleDeleteFile = async (item) => {
    if (!canManageFiles) {
      toast.info('Read-only guest session: only the project owner can delete items.');
      return;
    }
    const isFolder = item.isDirectory;
    const confirmMsg = isFolder
      ? `Delete folder "${item.fileName}" and all of its contents? This cannot be undone.`
      : `Delete file "${item.fileName}"? This cannot be undone.`;

    if (window.confirm(confirmMsg)) {
      try {
        const res = await fileService.deleteFile(item.id);
        if (res.success) {
          const itemPath = item.filePath || ('/' + item.fileName);
          const affectedFiles = files.filter(
            (f) => f.id === item.id || (f.filePath && f.filePath.startsWith(itemPath + '/'))
          );
          affectedFiles.forEach((f) => closeFile(f.id));

          const currentProjId = project?.id || projectId;
          const filesRes = await fileService.getProjectFiles(currentProjId);
          if (filesRes.success) {
            setFiles(filesRes.data);
          }
          toast.success(`Deleted ${item.fileName}`);
        }
      } catch (err) {
        toast.error('Failed to delete item: ' + (err.response?.data?.message || err.message));
      }
    }
  };

  if (loading) {
    return (
      <div
        className="d-flex flex-column align-items-center justify-content-center vh-100"
        style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }}
      >
        <div className="spinner-border mb-3" style={{ color: 'var(--primary-purple)', width: 44, height: 44 }} role="status"></div>
        <h5>Loading CodeCollab IDE Workspace...</h5>
        <span className="small" style={{ color: 'var(--text-secondary)' }}>
          Initializing files, language runtimes, and collaboration broker
        </span>
      </div>
    );
  }

  return (
    <div className="ide-container">
      {/* Top IDE Toolbar */}
      <header className="ide-topbar">
        {/* Left: Back button, Sidebar Toggle, Brand & Project Name */}
        <div className="d-flex align-items-center gap-2">
          <button
            type="button"
            onClick={handleBackToDashboard}
            className="btn btn-sm btn-link text-muted p-1"
            title="Back to Dashboard"
          >
            <ArrowLeft size={18} />
          </button>

          <button
            className={`btn btn-sm btn-link p-1 ${isSidebarOpen ? 'text-white' : 'text-muted'}`}
            onClick={() => setIsSidebarOpen(!isSidebarOpen)}
            title={isSidebarOpen ? "Collapse File Explorer" : "Expand File Explorer"}
          >
            <PanelLeft size={18} />
          </button>

          <div className="d-flex align-items-center gap-2 ms-1">
            <div className="brand-icon-box" style={{ width: 28, height: 28, borderRadius: 6 }}>
              <Code2 size={16} />
            </div>
            <span className="fw-bold text-white fs-6 text-truncate" style={{ maxWidth: '240px' }}>
              {project?.name || 'CodeCollab Workspace'}
            </span>
          </div>

          {roomCode && (
            <span
              className="badge font-mono d-none d-md-inline ms-2"
              style={{
                backgroundColor: 'var(--bg-input)',
                border: '1px solid var(--border-color)',
                color: 'var(--accent-purple)'
              }}
            >
              ROOM: {roomCode}
            </span>
          )}
        </div>

        {/* Center: Action Buttons (Save, Run) */}
        <div className="d-flex align-items-center gap-2">
          {canSaveFiles ? (
            <button
              className={`btn btn-sm ${unsavedChanges[activeFileId] ? 'btn-purple-gradient' : 'btn-ide'} d-flex align-items-center gap-1 px-3`}
              onClick={() => activeFileId && handleSaveFile(activeFileId)}
              title="Save File (Ctrl+S)"
            >
              <Save size={14} />
              <span className="d-none d-sm-inline">Save</span>
            </button>
          ) : (
            <span
              className="badge font-mono px-2 py-1"
              style={{
                backgroundColor: 'var(--bg-input)',
                border: '1px solid var(--border-color)',
                color: 'var(--text-secondary)',
                fontSize: '0.72rem'
              }}
              title="Read-only guest access — changes cannot be persisted to owner repository"
            >
              Read-Only Access
            </span>
          )}

          <button
            className="btn btn-sm btn-ide-success d-flex align-items-center gap-1 px-3 font-mono shadow-sm"
            onClick={handleRunCode}
            disabled={isRunning}
            title="Execute Code in Docker Sandbox"
          >
            {isRunning ? (
              <span className="spinner-border spinner-border-sm" role="status" style={{ width: 12, height: 12 }} />
            ) : (
              <Play size={14} fill="#fff" />
            )}
            <span>Run</span>
          </button>
        </div>

        {/* Right: Collaboration & Call & Share & Profile */}
        <div className="d-flex align-items-center gap-2">
          {roomCode && (
            <button
              className={`btn btn-sm ${
                webrtc.isInCall
                  ? 'btn-purple-gradient'
                  : showCollabPanel && collabTab === 'call'
                  ? 'btn-purple-gradient'
                  : 'btn-ide'
              } d-flex align-items-center gap-1 position-relative`}
              onClick={() => {
                if (!showCollabPanel) {
                  setShowCollabPanel(true);
                  setCollabTab('call');
                } else if (collabTab === 'call') {
                  setShowCollabPanel(false);
                } else {
                  setCollabTab('call');
                }
              }}
              title="Toggle Real-Time Video & Audio Call"
            >
              <Video size={14} />
              <span className="d-none d-md-inline">{webrtc.isInCall ? 'In Call' : 'Call'}</span>
              {webrtc.isInCall ? (
                <span
                  className="badge rounded-pill bg-success p-1 ms-1"
                  style={{ width: 6, height: 6 }}
                  title="Call connected"
                />
              ) : webrtc.activeCallCount > 0 ? (
                <span
                  className="badge rounded-pill bg-danger p-1 px-2 ms-1"
                  style={{ fontSize: '0.65rem' }}
                  title={`${webrtc.activeCallCount} active in call`}
                >
                  {webrtc.activeCallCount}
                </span>
              ) : null}
            </button>
          )}

          <button
            className="btn btn-sm btn-ide d-flex align-items-center gap-1"
            onClick={() => setShowShareModal(true)}
            title="Share & Invite Collaborators"
          >
            <Share2 size={14} />
            <span className="d-none d-md-inline">Share</span>
          </button>

          <button
            className={`btn btn-sm ${showCollabPanel && collabTab !== 'call' ? 'btn-purple-gradient' : 'btn-ide'} d-flex align-items-center gap-1 position-relative`}
            onClick={() => {
              if (!showCollabPanel) {
                setShowCollabPanel(true);
                setCollabTab('chat');
              } else if (collabTab !== 'call') {
                setShowCollabPanel(false);
              } else {
                setCollabTab('chat');
              }
            }}
            title="Toggle Live Collaborators & Chat Panel"
          >
            <Users size={14} />
            <span className="d-none d-md-inline">Collaborate</span>
            {collaborators.length > 0 && (
              <span
                className="badge rounded-pill p-1 px-2 ms-1"
                style={{ backgroundColor: 'var(--primary-purple)', color: '#fff', fontSize: '0.65rem' }}
              >
                {collaborators.length}
              </span>
            )}
          </button>

          <div className="avatar-circle ms-2">
            {user?.fullName ? user.fullName[0].toUpperCase() : 'U'}
          </div>
        </div>
      </header>

      {/* Main Workspace Layout */}
      <div className="ide-main-row">
        {/* Left Sidebar: File Tree (Collapsible, ~250px) */}
        <aside className={`ide-sidebar ${!isSidebarOpen ? 'collapsed' : ''}`}>
          <FileTree
            readOnly={!canManageFiles}
            onCreateFileClick={(target = '/') => {
              if (!canManageFiles) return;
              setTargetFolder(target);
              setShowCreateFileModal(true);
            }}
            onCreateFolderClick={(target = '/') => {
              if (!canManageFiles) return;
              setTargetFolder(target);
              setShowCreateFolderModal(true);
            }}
            onRenameFileClick={handleRenameFile}
            onDeleteFileClick={handleDeleteFile}
            onMoveFileClick={handleMoveFile}
          />
        </aside>

        {/* Center: Monaco Editor (flex-1) + Draggable Divider + Bottom Console Panel */}
        <main className="ide-editor-area">
          {/* Main Monaco Workspace */}
          <div className="ide-monaco-section">
            <CodeEditor
              onCodeChange={handleCodeChange}
              onCursorPositionChange={handleCursorPositionChange}
              remoteCursors={remoteCursors}
              canSave={canSaveFiles}
              onSaveFile={handleSaveFile}
            />
          </div>

          {/* Draggable Divider between Editor and Console */}
          <div
            className={`ide-console-resizer ${isDraggingConsole ? 'dragging' : ''}`}
            onMouseDown={handleMouseDownResize}
            title="Drag to resize console"
          >
            <div className="ide-console-resizer-line" />
          </div>

          {/* Bottom Docked Console Panel */}
          <div
            className="ide-console-section"
            style={{
              height: isConsoleCollapsed ? '38px' : `${consoleHeight}px`,
              minHeight: isConsoleCollapsed ? '38px' : '80px',
              maxHeight: isConsoleCollapsed ? '38px' : '75vh'
            }}
          >
            <TerminalPanel
              output={terminalOutput}
              error={terminalError}
              status={executionStatus}
              executionTime={executionTime}
              stdin={stdin}
              setStdin={setStdin}
              isRunning={isRunning}
              onRun={handleRunCode}
              onClear={() => {
                setTerminalOutput('');
                setTerminalError('');
                setExecutionStatus('');
              }}
              isCollapsed={isConsoleCollapsed}
              onToggleCollapse={() => setIsConsoleCollapsed(!isConsoleCollapsed)}
            />
          </div>
        </main>

        {/* Right Sidebar: Collaboration Panel */}
        {showCollabPanel && (
          <aside>
            <CollaborationPanel
              roomCode={roomCode}
              collaborators={collaborators}
              messages={chatMessages}
              onSendMessage={handleSendMessage}
              currentUser={user}
              isConnected={isWsConnected}
              connectionStatus={wsConnectionStatus}
              onLeaveRoom={handleLeaveRoom}
              onClose={() => setShowCollabPanel(false)}
              webrtcState={webrtc}
              initialTab={collabTab}
            />
          </aside>
        )}
      </div>

      {/* Floating Picture-in-Picture Call Window */}
      {isCallFloating && webrtc.isInCall && (
        <div
          className="position-fixed bottom-0 end-0 m-3 shadow-lg rounded-3 overflow-hidden"
          style={{
            width: '380px',
            height: '280px',
            zIndex: 9990,
            border: '1px solid #8B5CF6',
            boxShadow: '0 8px 32px rgba(0,0,0,0.6)'
          }}
        >
          <CallPanel
            webrtcState={webrtc}
            currentUser={user}
            roomCode={roomCode}
            isDocked={false}
            onToggleDock={() => {
              setIsCallFloating(false);
              setShowCollabPanel(true);
              setCollabTab('call');
            }}
            onClose={() => setIsCallFloating(false)}
          />
        </div>
      )}

      {/* Incoming Call Notification Banner */}
      <IncomingCallNotification
        alertInfo={webrtc.incomingCallAlert}
        onJoinCall={() => {
          setShowCollabPanel(true);
          setCollabTab('call');
          webrtc.joinCall();
        }}
        onDismiss={() => webrtc.setIncomingCallAlert(null)}
      />

      {/* Modals */}
      <CreateFileModal
        show={showCreateFileModal}
        onClose={() => setShowCreateFileModal(false)}
        onSubmit={handleCreateFile}
        loading={creatingFile}
        targetFolder={targetFolder}
      />

      <CreateFolderModal
        show={showCreateFolderModal}
        onClose={() => setShowCreateFolderModal(false)}
        onSubmit={handleCreateFolder}
        loading={creatingFolder}
        targetFolder={targetFolder}
      />

      <ShareModal
        show={showShareModal}
        onClose={() => setShowShareModal(false)}
        roomCode={roomCode}
        projectName={project?.name}
      />
    </div>
  );
};
