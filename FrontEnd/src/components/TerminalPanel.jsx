import React, { useState } from 'react';
import { Terminal, Trash2, Clock, CheckCircle2, AlertTriangle, AlertCircle, ChevronDown, ChevronUp, Play } from 'lucide-react';

export const TerminalPanel = ({
  output,
  error,
  status,
  executionTime,
  stdin,
  setStdin,
  onClear,
  isRunning,
  onRun,
  isCollapsed,
  onToggleCollapse
}) => {
  const [activeTab, setActiveTab] = useState('output');

  const handleTabClick = (tab) => {
    setActiveTab(tab);
    if (isCollapsed && onToggleCollapse) {
      onToggleCollapse();
    }
  };

  const getStatusBadge = () => {
    if (isRunning) {
      return (
        <span className="badge bg-warning text-dark d-flex align-items-center gap-1 font-mono" style={{ fontSize: '0.7rem' }}>
          <span className="spinner-border spinner-border-sm" role="status" style={{ width: 9, height: 9 }}></span>
          Running...
        </span>
      );
    }
    if (!status) return null;

    switch (status) {
      case 'SUCCESS':
        return (
          <span className="badge bg-success d-flex align-items-center gap-1 font-mono" style={{ fontSize: '0.7rem' }}>
            <CheckCircle2 size={11} /> Success
          </span>
        );
      case 'COMPILATION_ERROR':
        return (
          <span className="badge bg-warning text-dark d-flex align-items-center gap-1 font-mono" style={{ fontSize: '0.7rem' }}>
            <AlertTriangle size={11} /> Compilation Error
          </span>
        );
      case 'RUNTIME_ERROR':
        return (
          <span className="badge bg-danger d-flex align-items-center gap-1 font-mono" style={{ fontSize: '0.7rem' }}>
            <AlertCircle size={11} /> Runtime Error
          </span>
        );
      case 'TIMEOUT':
        return (
          <span className="badge bg-danger d-flex align-items-center gap-1 font-mono" style={{ fontSize: '0.7rem' }}>
            <Clock size={11} /> Timeout
          </span>
        );
      case 'DOCKER_UNAVAILABLE':
        return (
          <span
            className="badge d-flex align-items-center gap-1 font-mono"
            style={{ backgroundColor: 'var(--bg-input)', border: '1px solid var(--border-color)', color: 'var(--accent-purple)', fontSize: '0.7rem' }}
          >
            Docker Sandbox Required
          </span>
        );
      default:
        return <span className="badge bg-secondary font-mono" style={{ fontSize: '0.7rem' }}>{status}</span>;
    }
  };

  return (
    <div className="ide-terminal-panel h-100">
      {/* Console Toolbar Header */}
      <div
        className="d-flex align-items-center justify-content-between px-3 border-bottom user-select-none"
        style={{
          height: '38px',
          minHeight: '38px',
          backgroundColor: 'var(--bg-secondary)',
          borderColor: 'var(--border-color)'
        }}
      >
        {/* Left: Console Icon & Tabs */}
        <div className="d-flex align-items-center gap-2">
          <Terminal size={14} style={{ color: 'var(--accent-purple)' }} />
          <span
            className="small fw-semibold text-uppercase tracking-wider me-2 cursor-pointer"
            style={{ color: 'var(--text-secondary)', fontSize: '0.75rem' }}
            onClick={onToggleCollapse}
            title={isCollapsed ? "Expand Console" : "Collapse Console"}
          >
            Console
          </span>

          <ul className="nav nav-pills gap-1 mb-0">
            <li className="nav-item">
              <button
                className="btn btn-sm py-0 px-2 font-mono"
                style={{
                  fontSize: '0.75rem',
                  backgroundColor: activeTab === 'output' ? 'var(--primary-purple)' : 'transparent',
                  color: activeTab === 'output' ? '#fff' : 'var(--text-secondary)',
                  borderRadius: 6
                }}
                onClick={() => handleTabClick('output')}
              >
                Output {output && <span className="badge bg-light text-dark p-0 px-1 ms-1" style={{ fontSize: '0.65rem' }}>!</span>}
              </button>
            </li>
            <li className="nav-item">
              <button
                className="btn btn-sm py-0 px-2 font-mono"
                style={{
                  fontSize: '0.75rem',
                  backgroundColor: activeTab === 'input' ? 'var(--primary-purple)' : 'transparent',
                  color: activeTab === 'input' ? '#fff' : 'var(--text-secondary)',
                  borderRadius: 6
                }}
                onClick={() => handleTabClick('input')}
              >
                Input (stdin) {stdin && <span className="badge p-0 px-1 ms-1" style={{ backgroundColor: 'var(--accent-purple)', fontSize: '0.65rem' }}>•</span>}
              </button>
            </li>
            <li className="nav-item">
              <button
                className="btn btn-sm py-0 px-2 font-mono"
                style={{
                  fontSize: '0.75rem',
                  backgroundColor: activeTab === 'error' ? 'var(--status-danger)' : 'transparent',
                  color: activeTab === 'error' ? '#fff' : 'var(--text-secondary)',
                  borderRadius: 6
                }}
                onClick={() => handleTabClick('error')}
              >
                Errors {error && <span className="badge bg-light text-danger p-0 px-1 ms-1" style={{ fontSize: '0.65rem' }}>!</span>}
              </button>
            </li>
          </ul>
        </div>

        {/* Right: Status Badges, Clear, Collapse Toggle */}
        <div className="d-flex align-items-center gap-2">
          {getStatusBadge()}

          {executionTime !== undefined && executionTime > 0 && (
            <span
              className="badge font-mono d-flex align-items-center gap-1"
              style={{
                backgroundColor: 'var(--bg-input)',
                border: '1px solid var(--border-color)',
                color: 'var(--text-secondary)',
                fontSize: '0.7rem'
              }}
            >
              <Clock size={11} /> {executionTime} ms
            </span>
          )}

          <button
            className="btn btn-sm btn-link text-muted p-1 ms-1"
            title="Clear Console"
            onClick={onClear}
          >
            <Trash2 size={13} />
          </button>

          <button
            className="btn btn-sm btn-link text-muted p-1"
            title={isCollapsed ? "Expand Console" : "Collapse Console"}
            onClick={onToggleCollapse}
          >
            {isCollapsed ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
          </button>
        </div>
      </div>

      {/* Terminal Content Body */}
      {!isCollapsed && (
        <div
          className="flex-1 overflow-auto p-3 font-mono"
          style={{
            fontSize: '0.85rem',
            backgroundColor: 'var(--bg-primary)',
            height: 'calc(100% - 38px)'
          }}
        >
          {activeTab === 'output' && (
            <div>
              {output ? (
                <pre className="mb-0 text-light" style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
                  {output}
                </pre>
              ) : isRunning ? (
                <div className="fst-italic" style={{ color: 'var(--secondary-purple)' }}>
                  Executing program in Docker sandbox...
                </div>
              ) : (
                <div className="small" style={{ color: 'var(--text-muted)' }}>
                  Click <strong>"Run"</strong> in the top toolbar to execute your code. Standard output will appear here.
                </div>
              )}
            </div>
          )}

          {activeTab === 'input' && (
            <div className="h-100 d-flex flex-column">
              <span className="small mb-2" style={{ color: 'var(--text-secondary)' }}>
                Provide Standard Input (stdin) to pass to your program:
              </span>
              <textarea
                className="form-control form-control-sm form-control-purple font-mono flex-1 shadow-none"
                style={{ resize: 'none', minHeight: '80px' }}
                placeholder="Enter custom input lines here..."
                value={stdin}
                onChange={(e) => setStdin(e.target.value)}
              />
            </div>
          )}

          {activeTab === 'error' && (
            <div>
              {error ? (
                <pre className="mb-0 text-danger" style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}>
                  {error}
                </pre>
              ) : (
                <div className="small" style={{ color: 'var(--text-muted)' }}>
                  No compilation or runtime errors.
                </div>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
