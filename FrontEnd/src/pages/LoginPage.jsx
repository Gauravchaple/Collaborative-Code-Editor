import React, { useState, useEffect } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { Code2, LogIn, Lock, Mail, Eye, EyeOff, AlertCircle, ArrowRight } from 'lucide-react';
import { toast } from 'react-toastify';

export const LoginPage = () => {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const { login, isAuthenticated } = useAuth();
  const navigate = useNavigate();

  // Redirect to dashboard immediately if already authenticated
  useEffect(() => {
    if (isAuthenticated) {
      navigate('/dashboard', { replace: true });
    }
  }, [isAuthenticated, navigate]);

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');

    const cleanEmail = email.trim();
    if (!cleanEmail) {
      setError('Please enter your email address');
      return;
    }
    if (!password) {
      setError('Please enter your password');
      return;
    }

    setLoading(true);

    try {
      await login(cleanEmail, password);
      toast.success('Welcome back to CodeCollab!');
      navigate('/dashboard', { replace: true });
    } catch (err) {
      const msg = err.response?.data?.message || err.message || 'Invalid email or password';
      setError(msg);
      toast.error(msg);
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="auth-page-wrapper d-flex align-items-center justify-content-center p-3 py-5 min-vh-100">
      <div className="container py-4">
        <div className="row align-items-center justify-content-center g-5">
          
          {/* LEFT COLUMN: CodeCollab Logo & Branding */}
          <div className="col-12 col-lg-6 text-center text-lg-start pe-lg-4">
            <div className="d-inline-flex align-items-center gap-3 mb-2">
              <div className="brand-icon-box" style={{ width: 56, height: 56, borderRadius: 14 }}>
                <Code2 size={32} />
              </div>
              <h1 className="brand-text display-5 fw-bold mb-0">
                Code<span className="purple-span">Collab</span>
              </h1>
            </div>
            <p className="text-secondary fs-5 mb-0" style={{ letterSpacing: '0.5px' }}>
              Real-Time Collaborative Online IDE
            </p>
          </div>

          {/* RIGHT COLUMN: Sign In Card */}
          <div className="col-12 col-md-10 col-lg-6 col-xl-5">
            <div className="auth-card">
              <div className="text-center mb-4">
                <h3 className="fw-bold text-white mb-2" style={{ letterSpacing: '-0.3px' }}>
                  Welcome Back
                </h3>
                <p className="text-secondary small mb-0">
                  Sign in to continue your coding journey.
                </p>
              </div>

              {/* Error Banner */}
              {error && (
                <div
                  className="alert d-flex align-items-center gap-2 small p-3 mb-4 rounded-3"
                  style={{
                    backgroundColor: 'rgba(239, 68, 68, 0.12)',
                    border: '1px solid rgba(239, 68, 68, 0.35)',
                    color: '#FCA5A5'
                  }}
                  role="alert"
                >
                  <AlertCircle size={18} className="flex-shrink-0" />
                  <div>{error}</div>
                </div>
              )}

              {/* Login Form */}
              <form onSubmit={handleSubmit}>
                {/* Email Address */}
                <div className="mb-3">
                  <label className="form-label small fw-medium text-secondary mb-1">
                    Email Address
                  </label>
                  <div className="input-group">
                    <span className="input-group-text input-group-text-purple">
                      <Mail size={16} />
                    </span>
                    <input
                      type="email"
                      required
                      autoComplete="email"
                      className="form-control form-control-purple form-control-purple-appended shadow-none"
                      placeholder="User@gmail.com"
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                    />
                  </div>
                </div>

                {/* Password */}
                <div className="mb-4">
                  <label className="form-label small fw-medium text-secondary mb-1">
                    Password
                  </label>
                  <div className="input-group">
                    <span className="input-group-text input-group-text-purple">
                      <Lock size={16} />
                    </span>
                    <input
                      type={showPassword ? 'text' : 'password'}
                      required
                      autoComplete="current-password"
                      className="form-control form-control-purple form-control-purple-appended shadow-none"
                      placeholder="••••••••"
                      value={password}
                      onChange={(e) => setPassword(e.target.value)}
                    />
                    <button
                      type="button"
                      className="btn input-icon-btn d-flex align-items-center px-3"
                      onClick={() => setShowPassword(!showPassword)}
                    >
                      {showPassword ? <EyeOff size={16} /> : <Eye size={16} />}
                    </button>
                  </div>
                </div>

                {/* Purple Submit Button */}
                <button
                  type="submit"
                  className="btn btn-purple-gradient w-100 d-flex align-items-center justify-content-center gap-2 mb-3"
                  disabled={loading}
                >
                  {loading ? (
                    <>
                      <span className="spinner-border spinner-border-sm" role="status" aria-hidden="true" />
                      <span>Signing in...</span>
                    </>
                  ) : (
                    <>
                      <LogIn size={18} />
                      <span>Sign In</span>
                    </>
                  )}
                </button>
              </form>

              {/* Link to Registration */}
              <div className="text-center mt-4 pt-3 border-top" style={{ borderColor: 'var(--border-subtle)' }}>
                <p className="small text-secondary mb-0">
                  Don't have an account?{' '}
                  <Link
                    to="/register"
                    className="fw-semibold text-decoration-none"
                    style={{ color: 'var(--accent-purple)' }}
                  >
                    Create Account <ArrowRight size={14} className="ms-1" />
                  </Link>
                </p>
              </div>
            </div>

          </div>
        </div>
      </div>
    </div>
  );
};
