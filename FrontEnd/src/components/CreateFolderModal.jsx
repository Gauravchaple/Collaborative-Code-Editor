import React, { useState } from 'react';
import { FolderPlus } from 'lucide-react';

export const CreateFolderModal = ({ show, onClose, onSubmit, loading, targetFolder = '/' }) => {
  const [folderName, setFolderName] = useState('');

  if (!show) return null;

  const handleSubmit = (e) => {
    e.preventDefault();
    const cleanName = folderName.trim();
    if (cleanName) {
      onSubmit(cleanName, targetFolder);
      setFolderName('');
    }
  };

  return (
    <div
      className="modal show d-block"
      tabIndex="-1"
      style={{ backgroundColor: 'rgba(11, 7, 20, 0.85)', backdropFilter: 'blur(8px)', zIndex: 1050 }}
    >
      <div className="modal-dialog modal-dialog-centered">
        <div className="modal-content card-dark text-light" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--border-color)' }}>
          <form onSubmit={handleSubmit}>
            <div className="modal-header border-bottom" style={{ borderColor: 'var(--border-color)' }}>
              <h5 className="modal-title d-flex align-items-center gap-2">
                <FolderPlus size={20} style={{ color: 'var(--accent-purple)' }} />
                New Folder
              </h5>
              <button type="button" className="btn-close btn-close-white" onClick={onClose}></button>
            </div>
            <div className="modal-body py-3">
              <div className="mb-3">
                <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                  Location
                </label>
                <div
                  className="form-control form-control-purple font-mono small py-1"
                  style={{ opacity: 0.85 }}
                >
                  {targetFolder || '/'}
                </div>
              </div>

              <div className="mb-3">
                <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                  Folder Name *
                </label>
                <input
                  type="text"
                  required
                  maxLength={150}
                  className="form-control form-control-purple font-mono shadow-none"
                  placeholder="e.g., components, utils, src"
                  value={folderName}
                  onChange={(e) => setFolderName(e.target.value)}
                  autoFocus
                />
                <span className="small" style={{ color: 'var(--text-muted)', fontSize: '0.75rem' }}>
                  Allowed: letters, numbers, dot, dash, underscore.
                </span>
              </div>
            </div>
            <div className="modal-footer border-top" style={{ borderColor: 'var(--border-color)' }}>
              <button type="button" className="btn btn-outline-purple btn-sm" onClick={onClose}>
                Cancel
              </button>
              <button
                type="submit"
                className="btn btn-purple-gradient btn-sm px-4 d-flex align-items-center gap-1"
                disabled={loading || !folderName.trim()}
              >
                {loading && <span className="spinner-border spinner-border-sm" role="status" />}
                Create Folder
              </button>
            </div>
          </form>
        </div>
      </div>
    </div>
  );
};
