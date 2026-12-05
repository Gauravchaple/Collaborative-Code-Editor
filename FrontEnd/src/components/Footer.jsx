import React from 'react';
import { Code2, Instagram, Facebook, Linkedin } from 'lucide-react';

export const Footer = () => {
  return (
    <footer
      className="pt-5 pb-4 mt-auto border-top"
      style={{
        backgroundColor: 'var(--bg-secondary)',
        borderColor: 'var(--border-color)',
        color: 'var(--text-secondary)'
      }}
    >
      <div className="container">
        <div className="row g-4 mb-4 align-items-start justify-content-between">
          
          {/* COLUMN 1: CodeCollab & Description */}
          <div className="col-12 col-md-7 col-lg-7 pe-lg-4">
            <div className="d-flex align-items-center gap-2 mb-3">
              <div className="brand-icon-box" style={{ width: 34, height: 34, borderRadius: 9 }}>
                <Code2 size={18} />
              </div>
              <span className="fw-bold fs-5 text-white">
                Code<span className="purple-span">Collab</span>
              </span>
            </div>
            <p className="small mb-0" style={{ lineHeight: '1.65', color: 'var(--text-secondary)' }}>
              CodeCollab is a high-performance, real-time collaborative cloud IDE.
              Built for developers and engineering teams to write, debug, compile,
              and execute code simultaneously with instant WebSocket synchronization
              and isolated sandbox runtimes.
            </p>
          </div>

          {/* COLUMN 2: Social Media Handles */}
          <div className="col-12 col-md-5 col-lg-4 ps-md-4">
            <h6 className="fw-bold text-white text-uppercase small mb-3" style={{ letterSpacing: '0.8px' }}>
              Social Media Handles
            </h6>
            <div className="d-flex flex-column gap-2 small">
              {/* Instagram */}
              <div className="d-flex align-items-center gap-2 footer-social-item" style={{ cursor: 'default' }}>
                <div className="footer-social-icon-box flex-shrink-0">
                  <Instagram size={15} />
                </div>
                <span className="text-white fw-medium">Instagram</span>
              </div>

              {/* Facebook */}
              <div className="d-flex align-items-center gap-2 footer-social-item" style={{ cursor: 'default' }}>
                <div className="footer-social-icon-box flex-shrink-0">
                  <Facebook size={15} />
                </div>
                <span className="text-white fw-medium">Facebook</span>
              </div>

              {/* LinkedIn */}
              <div className="d-flex align-items-center gap-2 footer-social-item" style={{ cursor: 'default' }}>
                <div className="footer-social-icon-box flex-shrink-0">
                  <Linkedin size={15} />
                </div>
                <span className="text-white fw-medium">LinkedIn</span>
              </div>
            </div>
          </div>

        </div>

        {/* Bottom Bar: Copyright Only */}
        <div
          className="pt-3 mt-4 border-top text-center small"
          style={{ borderColor: 'var(--border-subtle)', color: 'var(--text-muted)' }}
        >
          &copy; {new Date().getFullYear()} CodeCollab. All rights reserved.
        </div>
      </div>
    </footer>
  );
};
