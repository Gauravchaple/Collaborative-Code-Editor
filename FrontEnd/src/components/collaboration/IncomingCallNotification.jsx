import React from 'react';
import { PhoneCall, X } from 'lucide-react';

export const IncomingCallNotification = ({
  alertInfo,
  onJoinCall,
  onDismiss
}) => {
  if (!alertInfo) return null;

  return (
    <div
      className="position-fixed top-0 start-50 translate-middle-x mt-3 shadow-lg rounded-4 p-3 d-flex align-items-center gap-3"
      style={{
        zIndex: 9999,
        backgroundColor: '#171025',
        border: '1px solid #8B5CF6',
        boxShadow: '0 8px 32px rgba(139, 92, 246, 0.35)',
        minWidth: '320px',
        maxWidth: '480px',
        backdropFilter: 'blur(8px)',
        animation: 'slideDown 0.3s ease-out'
      }}
    >
      {/* Animated Phone Icon */}
      <div
        className="rounded-circle d-flex align-items-center justify-content-center flex-shrink-0"
        style={{
          width: 44,
          height: 44,
          backgroundColor: '#8B5CF6',
          color: '#FFF',
          boxShadow: '0 0 16px rgba(139, 92, 246, 0.6)'
        }}
      >
        <PhoneCall size={20} className="phone-pulse" />
      </div>

      {/* Information */}
      <div className="flex-1 overflow-hidden">
        <div className="fw-bold text-white small">Collaboration Call Started</div>
        <div className="text-truncate small" style={{ color: '#A89BBE', fontSize: '0.8rem' }}>
          {alertInfo.startedBy || 'A teammate'} is on call in this room.
        </div>
      </div>

      {/* Action Buttons */}
      <div className="d-flex align-items-center gap-2">
        <button
          type="button"
          className="btn btn-sm btn-purple-gradient px-3 py-1 fw-semibold d-flex align-items-center gap-1 shadow"
          onClick={onJoinCall}
        >
          Join
        </button>
        <button
          type="button"
          className="btn btn-sm btn-link text-muted p-1"
          onClick={onDismiss}
          title="Dismiss alert"
        >
          <X size={16} />
        </button>
      </div>
    </div>
  );
};
