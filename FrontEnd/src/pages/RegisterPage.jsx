import React, { useState, useEffect } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { Code2, UserPlus, Lock, Mail, User, Eye, EyeOff, AlertCircle, CheckCircle2, ArrowRight } from 'lucide-react';
import { toast } from 'react-toastify';

export const RegisterPage = () => {
  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [showConfirmPassword, setShowConfirmPassword] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const { register, isAuthenticated } = useAuth();
  const navigate = useNavigate();

  // Redirect to dashboard immediately if already authenticated
  useEffect(() => {
    if (isAuthenticated) {
      navigate('/dashboard', { replace: true });
    }
  }, [isAuthenticated, navigate]);

  // Compute password strength
  const getPasswordStrength = (pwd) => {
    if (!pwd) return { level: 0, label: '', className: '' };
    if (pwd.length < 6) return { level: 1, label: 'Too short (min 6 chars)', className: 'strength-weak' };

    let score = 0;
    if (pwd.length >= 8) score++;
    if (/[A-Z]/.test(pwd)) score++;
    if (/[0-9]/.test(pwd)) score++;
    if (/[^A-Za-z0-9]/.test(pwd)) score++;

    if (score <= 1) return { level: 2, label: 'Fair', className: 'strength-fair' };
    if (score === 2 || score === 3) return { level: 3, label: 'Good', className: 'strength-good' };
    return { level: 4, label: 'Strong', className: 'strength-strong' };
  };

  const strength = getPasswordStrength(password);
  const passwordsMatch = password && confirmPassword && password === confirmPassword;
  const passwordsMismatch = password && confirmPassword && password !== confirmPassword;

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');

    const cleanName = fullName.trim();
    const cleanEmail = email.trim();

    if (!cleanName || cleanName.length < 2) {
      setError('Full name must be at least 2 characters');
      return;
    }

    if (!cleanEmail) {
      setError('Please provide a valid email address');
      return;
    }

    if (password.length < 6) {
      setError('Password must be at least 6 characters');
      return;
    }

    if (password !== confirmPassword) {
      setError('Passwords do not match');
      return;
    }

    setLoading(true);

    try {
      await register(cleanName, cleanEmail, password, confirmPassword);
      toast.success('Account created! Welcome to CodeCollab.');
      navigate('/dashboard', { replace: true });
    } catch (err) {
      const msg = err.response?.data?.message || err.message || 'Registration failed';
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

          {/* RIGHT COLUMN: Register Card */}
          <div className="col-12 col-md-10 col-lg-6 col-xl-5">
            <div className="auth-card">
              <div className="text-center mb-4">
                <h3 className="fw-bold text-white mb-2" style={{ letterSpacing: '-0.3px' }}>
                  Create Your Account
                </h3>
                <p className="text-secondary small mb-0">
                  Start coding, building and collaborating with developers.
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

              <form onSubmit={handleSubmit}>
                {/* Full Name */}
                <div className="mb-3">
                  <label className="form-label small fw-medium text-secondary mb-1">
                    Full Name
                  </label>
                  <div className="input-group">
                    <span className="input-group-text input-group-text-purple">
                      <User size={16} />
                    </span>
                    <input
                      type="text"
                      required
                      autoComplete="name"
                      className="form-control form-control-purple form-control-purple-appended shadow-none"
                      placeholder="Full Name"
                      value={fullName}
                      onChange={(e) => setFullName(e.target.value)}
                    />
                  </div>
                </div>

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
                      placeholder="name@example.com"
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                    />
                  </div>
                </div>

                {/* Password */}
                <div className="mb-3">
                  <label className="form-label small fw-medium text-secondary mb-1">
                    Password (min. 6 characters)
                  </label>
                  <div className="input-group">
                    <span className="input-group-text input-group-text-purple">
                      <Lock size={16} />
                    </span>
                    <input
                      type={showPassword ? 'text' : 'password'}
                      required
                      minLength={6}
                      autoComplete="new-password"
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

                  {/* Password Strength Meter */}
                  {password && (
                    <div className="mt-2">
                      <div className="password-strength-track">
                        <div className={`password-strength-bar ${strength.className}`} />
                      </div>
                      <div className="d-flex justify-content-between align-items-center mt-1">
                        <span className="small text-muted" style={{ fontSize: '0.75rem' }}>
                          Strength: <span className="text-secondary fw-medium">{strength.label}</span>
                        </span>
                        {strength.level >= 3 && (
                          <span className="small text-success d-flex align-items-center gap-1" style={{ fontSize: '0.75rem' }}>
                            <CheckCircle2 size={12} /> Secure
                          </span>
                        )}
                      </div>
                    </div>
                  )}
                </div>

                {/* Confirm Password */}
                <div className="mb-4">
                  <label className="form-label small fw-medium text-secondary mb-1">
                    Confirm Password
                  </label>
                  <div className="input-group">
                    <span className="input-group-text input-group-text-purple">
                      <Lock size={16} />
                    </span>
                    <input
                      type={showConfirmPassword ? 'text' : 'password'}
                      required
                      minLength={6}
                      autoComplete="new-password"
                      className="form-control form-control-purple form-control-purple-appended shadow-none"
                      placeholder="••••••••"
                      value={confirmPassword}
                      onChange={(e) => setConfirmPassword(e.target.value)}
                    />
                    <button
                      type="button"
                      className="btn input-icon-btn d-flex align-items-center px-3"
                      onClick={() => setShowConfirmPassword(!showConfirmPassword)}
                    >
                      {showConfirmPassword ? <EyeOff size={16} /> : <Eye size={16} />}
                    </button>
                  </div>
                  {passwordsMatch && (
                    <div className="small text-success mt-1 d-flex align-items-center gap-1" style={{ fontSize: '0.75rem' }}>
                      <CheckCircle2 size={12} /> Passwords match
                    </div>
                  )}
                  {passwordsMismatch && (
                    <div className="small text-danger mt-1" style={{ fontSize: '0.75rem' }}>
                      Passwords do not match
                    </div>
                  )}
                </div>

                {/* Submit Button */}
                <button
                  type="submit"
                  className="btn btn-purple-gradient w-100 d-flex align-items-center justify-content-center gap-2 mb-3"
                  disabled={loading}
                >
                  {loading ? (
                    <>
                      <span className="spinner-border spinner-border-sm" role="status" aria-hidden="true" />
                      <span>Creating account...</span>
                    </>
                  ) : (
                    <>
                      <UserPlus size={18} />
                      <span>Create Account</span>
                    </>
                  )}
                </button>
              </form>

              {/* Link to Login */}
              <div className="text-center mt-4 pt-3 border-top" style={{ borderColor: 'var(--border-subtle)' }}>
                <p className="small text-secondary mb-0">
                  Already have an account?{' '}
                  <Link
                    to="/login"
                    className="fw-semibold text-decoration-none"
                    style={{ color: 'var(--accent-purple)' }}
                  >
                    Sign In <ArrowRight size={14} className="ms-1" />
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
