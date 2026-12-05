import React, { useState } from 'react';
import { Copy, Check, Share2 } from 'lucide-react';
import { toast } from 'react-toastify';

export const ShareModal = ({ show, onClose, roomCode, projectName }) => {
  const [copied, setCopied] = useState(false);
  const [copiedLink, setCopiedLink] = useState(false);

  if (!show) return null;

  const handleCopyCode = () => {
    if (roomCode) {
      navigator.clipboard.writeText(roomCode);
      setCopied(true);
      toast.success('Room code copied to clipboard!');
      setTimeout(() => setCopied(false), 2000);
    }
  };

  const handleCopyLink = () => {
    if (roomCode) {
      const shareUrl = `${window.location.origin}/editor/room/${roomCode}`;
      navigator.clipboard.writeText(shareUrl);
      setCopiedLink(true);
      toast.success('Direct room invite link copied to clipboard!');
      setTimeout(() => setCopiedLink(false), 2000);
    }
  };

  return (
    <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(11, 7, 20, 0.85)', backdropFilter: 'blur(8px)' }}>
      <div className="modal-dialog modal-dialog-centered">
        <div className="modal-content card-dark text-light" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--border-color)' }}>
          <div className="modal-header border-bottom" style={{ borderColor: 'var(--border-color)' }}>
            <h5 className="modal-title d-flex align-items-center gap-2">
              <Share2 size={20} style={{ color: 'var(--accent-purple)' }} />
              Invite Collaborators
            </h5>
            <button type="button" className="btn-close btn-close-white" onClick={onClose}></button>
          </div>
          <div className="modal-body py-4">
            <p className="small mb-4" style={{ color: 'var(--text-secondary)' }}>
              Share this room code or direct link with team members to collaborate in real-time on <strong className="text-white">{projectName}</strong>.
            </p>

            {/* Room Code */}
            <label className="form-label small text-uppercase" style={{ color: 'var(--text-muted)', fontSize: '0.72rem' }}>
              Room Code
            </label>
            <div className="input-group mb-4">
              <input
                type="text"
                readOnly
                className="form-control form-control-purple font-mono fw-bold fs-5 shadow-none"
                style={{ color: 'var(--accent-purple)' }}
                value={roomCode || 'Generating...'}
              />
              <button
                className="btn btn-outline-purple d-flex align-items-center gap-1"
                type="button"
                onClick={handleCopyCode}
              >
                {copied ? <Check size={16} /> : <Copy size={16} />}
                <span>{copied ? 'Copied' : 'Copy Code'}</span>
              </button>
            </div>

            {/* Direct Link */}
            <label className="form-label small text-uppercase" style={{ color: 'var(--text-muted)', fontSize: '0.72rem' }}>
              Direct Invite URL
            </label>
            <div className="input-group">
              <input
                type="text"
                readOnly
                className="form-control form-control-purple small shadow-none"
                value={`${window.location.origin}/editor/room/${roomCode}`}
              />
              <button
                className="btn btn-outline-purple d-flex align-items-center gap-1"
                type="button"
                onClick={handleCopyLink}
              >
                {copiedLink ? <Check size={16} /> : <Copy size={16} />}
                <span>{copiedLink ? 'Copied' : 'Copy Link'}</span>
              </button>
            </div>
          </div>
          <div className="modal-footer border-top" style={{ borderColor: 'var(--border-color)' }}>
            <button type="button" className="btn btn-purple-gradient btn-sm px-4" onClick={onClose}>
              Done
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
