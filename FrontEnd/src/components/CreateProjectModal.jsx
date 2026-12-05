import React, { useState } from 'react';
import { FolderPlus } from 'lucide-react';

export const CreateProjectModal = ({ show, onClose, onSubmit, loading }) => {
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');

  if (!show) return null;

  const handleSubmit = (e) => {
    e.preventDefault();
    if (name.trim()) {
      onSubmit(name.trim(), description.trim());
      setName('');
      setDescription('');
    }
  };

  return (
    <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(11, 7, 20, 0.85)', backdropFilter: 'blur(8px)' }}>
      <div className="modal-dialog modal-dialog-centered">
        <div className="modal-content card-dark text-light" style={{ backgroundColor: 'var(--bg-card)', borderColor: 'var(--border-color)' }}>
          <form onSubmit={handleSubmit}>
            <div className="modal-header border-bottom" style={{ borderColor: 'var(--border-color)' }}>
              <h5 className="modal-title d-flex align-items-center gap-2">
                <FolderPlus size={20} style={{ color: 'var(--accent-purple)' }} />
                Create New Project
              </h5>
              <button type="button" className="btn-close btn-close-white" onClick={onClose}></button>
            </div>
            <div className="modal-body py-3">
              <div className="mb-3">
                <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                  Project Name *
                </label>
                <input
                  type="text"
                  required
                  maxLength={120}
                  className="form-control form-control-purple shadow-none"
                  placeholder="e.g., Algorithmic Trading Bot, Spring Boot REST"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  autoFocus
                />
              </div>

              <div className="mb-3">
                <label className="form-label small fw-medium mb-1" style={{ color: 'var(--text-secondary)' }}>
                  Description (Optional)
                </label>
                <textarea
                  className="form-control form-control-purple shadow-none"
                  rows={3}
                  placeholder="Briefly describe what this project does..."
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                />
              </div>
            </div>
            <div className="modal-footer border-top" style={{ borderColor: 'var(--border-color)' }}>
              <button type="button" className="btn btn-outline-purple btn-sm" onClick={onClose}>
                Cancel
              </button>
              <button
                type="submit"
                className="btn btn-purple-gradient btn-sm px-4 d-flex align-items-center gap-1"
                disabled={loading || !name.trim()}
              >
                {loading && <span className="spinner-border spinner-border-sm" role="status" />}
                Create Project
              </button>
            </div>
          </form>
        </div>
      </div>
    </div>
  );
};
