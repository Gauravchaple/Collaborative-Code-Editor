import React from 'react';
import { Link } from 'react-router-dom';
import { Navbar } from '../components/Navbar';
import { Footer } from '../components/Footer';
import {
  Code2,
  Users,
  Terminal,
  Cpu,
  Zap,
  Shield,
  Layers,
  ArrowRight
} from 'lucide-react';

export const LandingPage = () => {
  return (
    <div className="d-flex flex-column min-vh-100" style={{ backgroundColor: 'var(--bg-primary)', color: 'var(--text-primary)' }}>
      <Navbar />

      {/* Hero Section */}
      <section
        className="py-5 text-center position-relative overflow-hidden"
        style={{
          background: 'radial-gradient(circle at 50% 20%, rgba(139, 92, 246, 0.18) 0%, rgba(11, 7, 20, 0.95) 70%)'
        }}
      >
        <div className="container py-5">
          <div className="row justify-content-center">
            <div className="col-lg-9">
              <span
                className="badge rounded-pill px-3 py-2 mb-4 d-inline-flex align-items-center gap-2"
                style={{
                  backgroundColor: 'rgba(139, 92, 246, 0.15)',
                  border: '1px solid var(--primary-purple)',
                  color: 'var(--accent-purple)'
                }}
              >
                <Zap size={14} /> Full-Stack Java 21 & React IDE Platform
              </span>

              <h1 className="display-4 fw-bold text-white mb-4 tracking-tight">
                Real-Time Collaborative <br />
                <span className="purple-span">Online Code Editor</span>
              </h1>

              <p className="lead mb-5 px-lg-5 fs-5" style={{ color: 'var(--text-secondary)' }}>
                Write, compile, and execute Java, Python, and C++ code in isolated Docker sandboxes.
                Collaborate with developers simultaneously with live presence tracking and instant room chat.
              </p>

              <div className="d-flex justify-content-center gap-3 flex-wrap">
                <Link to="/register" className="btn btn-purple-gradient btn-lg px-4 py-3 d-flex align-items-center gap-2">
                  Start Coding Free <ArrowRight size={18} />
                </Link>
                <Link to="/login" className="btn btn-outline-purple btn-lg px-4 py-3">
                  Sign In
                </Link>
              </div>
            </div>
          </div>

          {/* Editor Workspace Preview Mockup */}
          <div className="row justify-content-center mt-5 pt-3">
            <div className="col-lg-10">
              <div
                className="card card-dark border-secondary shadow-lg overflow-hidden text-start"
                style={{ borderColor: 'var(--border-color)', backgroundColor: 'var(--bg-card)' }}
              >
                {/* Mock IDE topbar */}
                <div
                  className="p-2 px-3 border-bottom d-flex align-items-center justify-content-between"
                  style={{ backgroundColor: 'var(--bg-secondary)', borderColor: 'var(--border-color)' }}
                >
                  <div className="d-flex align-items-center gap-2">
                    <span className="rounded-circle" style={{ width: 10, height: 10, backgroundColor: '#EF4444' }}></span>
                    <span className="rounded-circle" style={{ width: 10, height: 10, backgroundColor: '#F59E0B' }}></span>
                    <span className="rounded-circle" style={{ width: 10, height: 10, backgroundColor: '#10B981' }}></span>
                    <span className="small ms-2 font-mono" style={{ color: 'var(--text-secondary)' }}>CodeCollab IDE &mdash; BinarySearch.java</span>
                  </div>
                  <div className="d-flex align-items-center gap-2">
                    <span
                      className="badge d-flex align-items-center gap-1 font-mono"
                      style={{
                        backgroundColor: 'rgba(16, 185, 129, 0.15)',
                        border: '1px solid #10B981',
                        color: '#10B981'
                      }}
                    >
                      <span className="online-pulse"></span> 3 Collaborators Live
                    </span>
                  </div>
                </div>

                {/* Mock IDE body */}
                <div className="row g-0">
                  <div
                    className="col-3 border-end p-3 d-none d-md-block"
                    style={{ backgroundColor: 'var(--bg-secondary)', borderColor: 'var(--border-color)' }}
                  >
                    <div className="small fw-bold mb-2" style={{ color: 'var(--text-muted)' }}>EXPLORER</div>
                    <div className="small font-mono mb-1" style={{ color: 'var(--accent-purple)' }}>📁 src/main/java</div>
                    <div className="small font-mono text-light ps-3 mb-1">📄 BinarySearch.java</div>
                    <div className="small font-mono ps-3 mb-1" style={{ color: 'var(--text-secondary)' }}>📄 Solution.py</div>
                    <div className="small font-mono ps-3" style={{ color: 'var(--text-secondary)' }}>📄 GraphAlgorithms.cpp</div>
                  </div>
                  <div
                    className="col-md-9 p-3 font-mono"
                    style={{ backgroundColor: 'var(--bg-editor)', fontSize: '0.88rem', color: 'var(--text-primary)' }}
                  >
                    <div style={{ color: 'var(--text-muted)' }}>// Real-time collaborative coding session</div>
                    <div><span style={{ color: 'var(--primary-purple)' }}>public class</span> <span style={{ color: '#FBBF24' }}>BinarySearch</span> {'{'}</div>
                    <div className="ps-4"><span style={{ color: 'var(--primary-purple)' }}>public static int</span> <span style={{ color: '#38BDF8' }}>search</span>(int[] nums, int target) {'{'}</div>
                    <div className="ps-5">int left = 0, right = nums.length - 1;</div>
                    <div className="ps-5"><span style={{ color: 'var(--primary-purple)' }}>while</span> (left &lt;= right) {'{'}</div>
                    <div className="ps-5 ps-3">int mid = left + (right - left) / 2;</div>
                    <div className="ps-5 ps-3"><span style={{ color: 'var(--primary-purple)' }}>if</span> (nums[mid] == target) <span style={{ color: 'var(--primary-purple)' }}>return</span> mid;</div>
                    <div className="ps-5">{'}'}</div>
                    <div className="ps-5"><span style={{ color: 'var(--primary-purple)' }}>return</span> -1;</div>
                    <div className="ps-4">{'}'}</div>
                    <div>{'}'}</div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* Features Section */}
      <section className="py-5" style={{ backgroundColor: 'var(--bg-secondary)' }}>
        <div className="container py-4">
          <div className="text-center mb-5">
            <h2 className="fw-bold text-white mb-3">Engineered for Full-Stack Performance</h2>
            <p style={{ color: 'var(--text-secondary)' }}>Explore the capabilities built into CodeCollab.</p>
          </div>

          <div className="row g-4">
            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(139, 92, 246, 0.15)', color: 'var(--accent-purple)' }}
                >
                  <Terminal size={24} />
                </div>
                <h5 className="text-white fw-bold">Docker Sandbox Execution</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Run Java 21, Python 3, and C++ code in secure, non-root isolated containers with strict memory, CPU, and execution timeouts.
                </p>
              </div>
            </div>

            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(16, 185, 129, 0.15)', color: '#10B981' }}
                >
                  <Users size={24} />
                </div>
                <h5 className="text-white fw-bold">Live Room Collaboration</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Generate room codes and invite developers instantly. Code simultaneously, see live collaborator presence, and chat in real-time via WebSockets.
                </p>
              </div>
            </div>

            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(192, 132, 252, 0.15)', color: 'var(--accent-purple)' }}
                >
                  <Code2 size={24} />
                </div>
                <h5 className="text-white fw-bold">Monaco Editor Integration</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Enjoy the full power of VS Code's editor in your browser: syntax highlighting, multiple tabs, line numbers, and keyboard shortcuts.
                </p>
              </div>
            </div>

            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(245, 158, 11, 0.15)', color: '#F59E0B' }}
                >
                  <Shield size={24} />
                </div>
                <h5 className="text-white fw-bold">Spring Security & JWT</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Stateless authentication, BCrypt password hashing, and role-based project ownership checks ensure complete workspace security.
                </p>
              </div>
            </div>

            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(239, 68, 68, 0.15)', color: '#EF4444' }}
                >
                  <Layers size={24} />
                </div>
                <h5 className="text-white fw-bold">Full Project & File CRUD</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Create multiple files, rename, edit, and organize within persistent MySQL projects. Real-time changes are synchronized seamlessly.
                </p>
              </div>
            </div>

            <div className="col-md-4">
              <div className="card-dark p-4 h-100">
                <div
                  className="p-3 rounded-3 d-inline-block mb-3"
                  style={{ backgroundColor: 'rgba(139, 92, 246, 0.15)', color: 'var(--accent-purple)' }}
                >
                  <Cpu size={24} />
                </div>
                <h5 className="text-white fw-bold">Interactive Console</h5>
                <p className="small mb-0" style={{ color: 'var(--text-secondary)' }}>
                  Pass custom standard input (stdin) to interactive algorithms, view standard output, and debug compilation and runtime errors.
                </p>
              </div>
            </div>
          </div>
        </div>
      </section>

      <Footer />
    </div>
  );
};
