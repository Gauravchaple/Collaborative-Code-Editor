import React, { useState, useRef, useEffect } from 'react';
import { Users, MessageSquare, Send, Copy, Check, X, LogOut, Video } from 'lucide-react';
import { toast } from 'react-toastify';
import { CallPanel } from './collaboration/CallPanel';
import { resolvePanelConnectionState } from '../utils/roomLifecycle';

export const CollaborationPanel = ({
  roomCode,
  collaborators = [],
  messages = [],
  onSendMessage,
  currentUser,
  isConnected = true,
  connectionStatus,
  onLeaveRoom,
  onClose,
  webrtcState,
  initialTab = 'chat'
}) => {
  const [activeTab, setActiveTab] = useState(initialTab); // 'chat', 'users', or 'call'
  const [inputMsg, setInputMsg] = useState('');
  const [copied, setCopied] = useState(false);
  const messagesEndRef = useRef(null);
  const effectiveConnectionState = resolvePanelConnectionState(isConnected, connectionStatus);
  const isEffectivelyConnected = effectiveConnectionState === 'connected';
  const isDisconnected = effectiveConnectionState === 'disconnected';

  useEffect(() => {
    if (initialTab) {
      setActiveTab(initialTab);
    }
  }, [initialTab]);

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  const handleCopyCode = () => {
    if (roomCode) {
      navigator.clipboard.writeText(roomCode);
      setCopied(true);
      toast.success('Room Code copied to clipboard!');
      setTimeout(() => setCopied(false), 2000);
    }
  };

  const handleSend = (e) => {
    e.preventDefault();
    if (inputMsg.trim()) {
      onSendMessage(inputMsg.trim());
      setInputMsg('');
    }
  };

  const handleLeaveClick = () => {
    if (onLeaveRoom) {
      onLeaveRoom();
    }
  };

  return (
    <div className="ide-collaboration-sidebar">
      {/* Header */}
      <div
        className="d-flex align-items-center justify-content-between p-2 px-3 border-bottom"
        style={{ backgroundColor: 'var(--bg-secondary)', borderColor: 'var(--border-color)' }}
      >
        <div className="d-flex align-items-center gap-2">
          {isEffectivelyConnected ? (
            <span className="online-pulse"></span>
          ) : (
            <span
              className={`badge rounded-pill ${isDisconnected ? 'bg-danger' : 'bg-warning'} p-1`}
              style={{ width: 8, height: 8 }}
              title={isDisconnected ? 'WebSocket disconnected' : 'Connecting to WebSocket server...'}
            />
          )}
          <span className="small fw-semibold text-uppercase tracking-wider" style={{ color: 'var(--text-secondary)', fontSize: '0.75rem' }}>
            {isEffectivelyConnected ? 'Live Room' : isDisconnected ? 'Disconnected' : 'Connecting...'}
          </span>
        </div>
        <button
          className="btn btn-sm btn-link text-muted p-0"
          title="Close Collaboration Panel"
          onClick={onClose}
        >
          <X size={15} />
        </button>
      </div>

      {/* Room Code Banner */}
      <div
        className="p-3 border-bottom"
        style={{
          background: 'linear-gradient(135deg, rgba(25, 19, 41, 0.95), rgba(33, 24, 51, 0.95))',
          borderColor: 'var(--border-color)'
        }}
      >
        <div className="d-flex align-items-center justify-content-between">
          <div>
            <div className="small text-uppercase" style={{ fontSize: '0.7rem', color: 'var(--text-muted)' }}>ROOM CODE</div>
            <div className="font-mono fw-bold fs-5" style={{ color: 'var(--accent-purple)' }}>{roomCode || 'Connecting...'}</div>
          </div>
          <button
            className="btn btn-sm btn-outline-purple d-flex align-items-center gap-1"
            onClick={handleCopyCode}
            disabled={!roomCode}
            title="Copy room code to invite developers"
          >
            {copied ? <Check size={14} /> : <Copy size={14} />}
            <span style={{ fontSize: '0.75rem' }}>{copied ? 'Copied' : 'Copy'}</span>
          </button>
        </div>
      </div>

      {/* Navigation Tabs (Chat / Users / Call) */}
      <div className="d-flex border-bottom" style={{ borderColor: 'var(--border-color)' }}>
        <button
          className={`btn flex-1 py-2 text-center small fw-semibold border-0 rounded-0 ${
            activeTab === 'chat' ? 'border-bottom' : ''
          }`}
          style={{
            backgroundColor: activeTab === 'chat' ? 'var(--bg-card)' : 'transparent',
            borderColor: activeTab === 'chat' ? 'var(--primary-purple)' : 'transparent',
            borderBottomWidth: activeTab === 'chat' ? '2px' : '0',
            color: activeTab === 'chat' ? 'var(--primary-purple)' : 'var(--text-secondary)',
            fontSize: '0.78rem'
          }}
          onClick={() => setActiveTab('chat')}
        >
          <MessageSquare size={13} className="me-1" /> Chat ({messages.length})
        </button>
        <button
          className={`btn flex-1 py-2 text-center small fw-semibold border-0 rounded-0 ${
            activeTab === 'users' ? 'border-bottom' : ''
          }`}
          style={{
            backgroundColor: activeTab === 'users' ? 'var(--bg-card)' : 'transparent',
            borderColor: activeTab === 'users' ? 'var(--primary-purple)' : 'transparent',
            borderBottomWidth: activeTab === 'users' ? '2px' : '0',
            color: activeTab === 'users' ? 'var(--primary-purple)' : 'var(--text-secondary)',
            fontSize: '0.78rem'
          }}
          onClick={() => setActiveTab('users')}
        >
          <Users size={13} className="me-1" /> Collaborators ({collaborators.length})
        </button>
        <button
          className={`btn flex-1 py-2 text-center small fw-semibold border-0 rounded-0 position-relative ${
            activeTab === 'call' ? 'border-bottom' : ''
          }`}
          style={{
            backgroundColor: activeTab === 'call' ? 'var(--bg-card)' : 'transparent',
            borderColor: activeTab === 'call' ? 'var(--primary-purple)' : 'transparent',
            borderBottomWidth: activeTab === 'call' ? '2px' : '0',
            color: activeTab === 'call' ? 'var(--primary-purple)' : 'var(--text-secondary)',
            fontSize: '0.78rem'
          }}
          onClick={() => setActiveTab('call')}
        >
          <Video size={13} className="me-1" />
          <span>Call</span>
          {webrtcState?.isInCall ? (
            <span
              className="badge rounded-pill bg-success ms-1 p-1"
              style={{ width: 6, height: 6 }}
              title="You are in an active call"
            />
          ) : webrtcState?.activeCallCount > 0 ? (
            <span
              className="badge rounded-pill bg-danger ms-1 px-1 py-0"
              style={{ fontSize: '0.62rem' }}
              title="Active call in room"
            >
              {webrtcState.activeCallCount}
            </span>
          ) : null}
        </button>
      </div>

      {/* Tab Content: Users */}
      {activeTab === 'users' && (
        <div className="flex-1 overflow-auto p-3 d-flex flex-column" style={{ minHeight: '260px' }}>
          <div className="small text-uppercase mb-2" style={{ color: 'var(--text-muted)', fontSize: '0.7rem' }}>
            ACTIVE IN ROOM ({collaborators.length})
          </div>

          {collaborators.length === 0 ? (
            <div className="text-center small py-4" style={{ color: 'var(--text-muted)' }}>
              No other collaborators active right now.
            </div>
          ) : (
            <ul className="list-unstyled mb-0">
              {collaborators.map((c, idx) => {
                const isMe = c.userId === currentUser?.userId || c.userId === currentUser?.id;
                return (
                  <li
                    key={c.userId || c.username || idx}
                    className="d-flex align-items-center justify-content-between p-2 rounded-3 mb-2"
                    style={{ backgroundColor: 'var(--bg-input)', border: '1px solid var(--border-color)' }}
                  >
                    <div className="d-flex align-items-center gap-2 overflow-hidden flex-1 me-2">
                      <div
                        className="avatar-circle"
                        style={c.color ? { backgroundColor: c.color, color: '#000' } : {}}
                      >
                        {c.username ? c.username[0].toUpperCase() : 'U'}
                      </div>
                      <div className="overflow-hidden">
                        <div className="small fw-medium text-light text-truncate">
                          {c.username} {isMe && <span className="badge p-0 px-1 ms-1" style={{ backgroundColor: 'var(--border-color)', color: 'var(--text-secondary)' }}>You</span>}
                        </div>
                        <div className="small" style={{ fontSize: '0.7rem', color: 'var(--text-muted)' }}>
                          {c.status || 'ONLINE'}
                        </div>
                      </div>
                    </div>

                    <span className="online-pulse"></span>
                  </li>
                );
              })}
            </ul>
          )}

          {/* Single Leave Collaboration Room Button */}
          {roomCode && onLeaveRoom && (
            <div className="mt-auto pt-3 border-top" style={{ borderColor: 'var(--border-color)' }}>
              <button
                type="button"
                className="btn btn-sm btn-outline-danger w-100 d-flex align-items-center justify-content-center gap-2 py-2"
                onClick={handleLeaveClick}
                title="Leave this collaboration session"
              >
                <LogOut size={14} />
                <span className="fw-medium">Leave Collaboration Room</span>
              </button>
            </div>
          )}
        </div>
      )}

      {/* Tab Content: Chat */}
      {activeTab === 'chat' && (
        <div className="d-flex flex-column flex-1 overflow-hidden">
          <div className="flex-1 overflow-auto p-3 d-flex flex-column gap-2" style={{ backgroundColor: 'var(--bg-primary)' }}>
            {messages.length === 0 ? (
              <div className="text-center small my-auto" style={{ color: 'var(--text-muted)' }}>
                No chat messages yet.<br />Say hello to your collaborators!
              </div>
            ) : (
              messages.map((m, idx) => {
                if (m.type === 'JOIN' || m.type === 'LEAVE') {
                  return (
                    <div key={idx} className="chat-msg-system">
                      {m.content}
                    </div>
                  );
                }

                const isMe = m.senderId === currentUser?.userId || m.senderId === currentUser?.id;

                return (
                  <div
                    key={idx}
                    className={`d-flex flex-column ${isMe ? 'align-items-end' : 'align-items-start'}`}
                  >
                    {!isMe && (
                      <span className="small ps-1 mb-1" style={{ fontSize: '0.7rem', color: 'var(--text-muted)' }}>
                        {m.sender}
                      </span>
                    )}
                    <div className={`chat-msg-bubble ${isMe ? 'chat-msg-mine' : 'chat-msg-other'}`}>
                      {m.content}
                    </div>
                  </div>
                );
              })
            )}
            <div ref={messagesEndRef} />
          </div>

          {/* Chat Input */}
          <form
            onSubmit={handleSend}
            className="p-2 border-top d-flex gap-2"
            style={{ backgroundColor: 'var(--bg-secondary)', borderColor: 'var(--border-color)' }}
          >
            <input
              type="text"
              className="form-control form-control-sm form-control-purple shadow-none py-1"
              placeholder={
                !roomCode
                  ? (isDisconnected ? 'No active room' : 'Connecting to room...')
                  : isDisconnected
                  ? 'Disconnected from chat'
                  : !isEffectivelyConnected
                  ? 'Connecting to chat...'
                  : 'Type message and press Enter...'
              }
              value={inputMsg}
              onChange={(e) => setInputMsg(e.target.value)}
              disabled={!roomCode || !isEffectivelyConnected}
            />
            <button
              type="submit"
              className="btn btn-sm btn-purple-gradient px-3 d-flex align-items-center"
              disabled={!inputMsg.trim() || !roomCode || !isEffectivelyConnected}
              title="Send message"
            >
              <Send size={14} />
            </button>
          </form>
        </div>
      )}

      {/* Tab Content: Call */}
      {activeTab === 'call' && (
        <div className="flex-1 d-flex flex-column overflow-hidden">
          {webrtcState ? (
            <CallPanel
              webrtcState={webrtcState}
              currentUser={currentUser}
              roomCode={roomCode}
              isDocked={true}
              onClose={() => setActiveTab('chat')}
            />
          ) : (
            <div className="p-4 text-center text-muted small my-auto">
              WebRTC call state is initializing...
            </div>
          )}
        </div>
      )}
    </div>
  );
};
