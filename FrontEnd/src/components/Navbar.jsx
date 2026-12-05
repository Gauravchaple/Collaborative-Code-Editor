import React from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { Code2, LogOut, LayoutDashboard, PlusCircle } from 'lucide-react';

export const Navbar = ({ onNewProject }) => {
  const { user, isAuthenticated, logout } = useAuth();
  const navigate = useNavigate();

  const handleLogout = () => {
    logout();
    navigate('/login');
  };

  return (
    <nav className="navbar navbar-expand-lg navbar-dark navbar-custom px-4 py-2">
      <div className="container-fluid">
        <Link to={isAuthenticated ? "/dashboard" : "/login"} className="navbar-brand d-flex align-items-center gap-2">
          <div className="brand-icon-box" style={{ width: 34, height: 34, borderRadius: 8 }}>
            <Code2 size={20} />
          </div>
          <span className="brand-text fs-5">
            Code<span className="purple-span">Collab</span>
          </span>
        </Link>

        <button
          className="navbar-toggler border-0"
          type="button"
          data-bs-toggle="collapse"
          data-bs-target="#navbarContent"
        >
          <span className="navbar-toggler-icon"></span>
        </button>

        <div className="collapse navbar-collapse" id="navbarContent">
          <ul className="navbar-nav me-auto mb-2 mb-lg-0 ms-lg-4">
          </ul>

          <div className="d-flex align-items-center gap-3 ms-auto">
            {isAuthenticated ? (
              <>
                {onNewProject && (
                  <button
                    className="btn btn-purple-gradient btn-sm d-flex align-items-center gap-1 py-1 px-3"
                    onClick={onNewProject}
                  >
                    <PlusCircle size={15} /> New Project
                  </button>
                )}
                <div className="dropdown">
                  <button
                    className="btn btn-ide dropdown-toggle d-flex align-items-center gap-2"
                    type="button"
                    data-bs-toggle="dropdown"
                  >
                    <div className="avatar-circle">
                      {user?.fullName ? user.fullName[0].toUpperCase() : 'U'}
                    </div>
                    <span className="d-none d-md-inline text-light">{user?.fullName || user?.email}</span>
                  </button>
                  <ul
                    className="dropdown-menu dropdown-menu-end dropdown-menu-dark shadow"
                    style={{
                      backgroundColor: 'var(--bg-card)',
                      borderColor: 'var(--border-color)',
                      borderRadius: 12
                    }}
                  >
                    <li className="px-3 py-2 small border-bottom" style={{ borderColor: 'var(--border-subtle)', color: 'var(--text-secondary)' }}>
                      Signed in as<br />
                      <strong className="text-white">{user?.email}</strong>
                    </li>
                    <li>
                      <Link to="/dashboard" className="dropdown-item d-flex align-items-center gap-2 py-2 text-light">
                        <LayoutDashboard size={16} /> My Projects
                      </Link>
                    </li>
                    <li><hr className="dropdown-divider" style={{ borderColor: 'var(--border-subtle)' }} /></li>
                    <li>
                      <button
                        className="dropdown-item text-danger d-flex align-items-center gap-2 py-2"
                        onClick={handleLogout}
                      >
                        <LogOut size={16} /> Sign out
                      </button>
                    </li>
                  </ul>
                </div>
              </>
            ) : (
              <div className="d-flex gap-2">
                <Link to="/login" className="btn btn-outline-purple btn-sm px-3">
                  Sign In
                </Link>
                <Link to="/register" className="btn btn-purple-gradient btn-sm px-3 py-1">
                  Create Account
                </Link>
              </div>
            )}
          </div>
        </div>
      </div>
    </nav>
  );
};
