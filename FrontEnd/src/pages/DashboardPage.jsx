import React, { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { projectService } from '../services/projectService';
import { roomService } from '../services/roomService';
import { isValidRoomCode, normalizeRoomCode } from '../utils/roomCode';
import { formatRoomError } from '../utils/roomLifecycle';
import { Navbar } from '../components/Navbar';
import { Footer } from '../components/Footer';
import { CreateProjectModal } from '../components/CreateProjectModal';
import {
  FolderCode,
  Plus,
  Users,
  Search,
  Clock,
  Trash2,
  Code,
  ArrowRight
} from 'lucide-react';
import { toast } from 'react-toastify';

export const DashboardPage = () => {
  const { user } = useAuth();
  const navigate = useNavigate();

  const [projects, setProjects] = useState([]);
  const [loading, setLoading] = useState(true);
  const [search, setSearch] = useState('');
  const [showCreateModal, setShowCreateModal] = useState(false);
  const [creating, setCreating] = useState(false);
  const [joinCode, setJoinCode] = useState('');
  const [joining, setJoining] = useState(false);

  useEffect(() => {
    fetchProjects();
  }, []);

  const fetchProjects = async () => {
    setLoading(true);
    try {
      const res = await projectService.getProjects();
      if (res.success) {
        setProjects(res.data);
      }
    } catch (err) {
      toast.error('Failed to load projects: ' + (err.response?.data?.message || err.message));
    } finally {
      setLoading(false);
    }
  };

  const handleCreateProject = async (name, description) => {
    setCreating(true);
    try {
      const res = await projectService.createProject(name, description);
      if (res.success && res.data) {
        toast.success(`Project "${name}" created!`);
        setShowCreateModal(false);
        navigate(`/editor/${res.data.id}`);
      }
    } catch (err) {
      toast.error('Could not create project: ' + (err.response?.data?.message || err.message));
    } finally {
      setCreating(false);
    }
  };

  const handleDeleteProject = async (e, projectId, projectName) => {
    e.stopPropagation();
    if (window.confirm(`Are you sure you want to permanently delete "${projectName}"?`)) {
      try {
        const res = await projectService.deleteProject(projectId);
        if (res.success) {
          toast.success(`Project "${projectName}" deleted`);
          setProjects((prev) => prev.filter((p) => p.id !== projectId));
        }
      } catch (err) {
        toast.error('Failed to delete project: ' + (err.response?.data?.message || err.message));
      }
    }
  };

  const handleJoinRoom = async (e) => {
    e.preventDefault();
    const cleanCode = normalizeRoomCode(joinCode);
    if (!cleanCode) return;

    if (!isValidRoomCode(cleanCode)) {
      toast.error('Invalid collaboration room code format');
      return;
    }

    setJoining(true);
    try {
      const res = await roomService.joinRoom(cleanCode);
      if (res.success && res.data) {
        const canonicalCode = normalizeRoomCode(res.data.roomCode || cleanCode);
        toast.success(`Joined room for "${res.data.projectName}"!`);
        navigate(`/editor/room/${canonicalCode}`);
      }
    } catch (err) {
      toast.error(formatRoomError(err, 'Invalid or inactive collaboration room code'));
    } finally {
      setJoining(false);
    }
  };

  const filteredProjects = projects.filter((p) =>
    p.name.toLowerCase().includes(search.toLowerCase()) ||
    (p.description && p.description.toLowerCase().includes(search.toLowerCase()))
  );

  const formatDate = (dateStr) => {
    if (!dateStr) return '';
    const date = new Date(dateStr);
    return date.toLocaleDateString(undefined, {
      month: 'short',
      day: 'numeric',
      year: 'numeric'
    });
  };

  return (
    <div className="d-flex flex-column min-vh-100" style={{ backgroundColor: 'var(--bg-primary)' }}>
      <Navbar onNewProject={() => setShowCreateModal(true)} />

      <main className="container py-5 flex-1">
        {/* Welcome Header with Purple Aura */}
        <div className="row mb-5 align-items-center">
          <div className="col-lg-8">
            <div className="d-flex align-items-center gap-3 mb-2">
              <div className="avatar-circle" style={{ width: 48, height: 48, fontSize: '1.25rem' }}>
                {user?.fullName ? user.fullName[0].toUpperCase() : 'U'}
              </div>
              <div>
                <h2 className="fw-bold text-white mb-0" style={{ letterSpacing: '-0.3px' }}>
                  Welcome back, {user?.fullName || 'Developer'}!
                </h2>
                <span className="small" style={{ color: 'var(--text-secondary)' }}>{user?.email}</span>
              </div>
            </div>
          </div>

          <div className="col-lg-4 mt-4 mt-lg-0 text-lg-end">
            <button
              className="btn btn-purple-gradient d-inline-flex align-items-center gap-2"
              onClick={() => setShowCreateModal(true)}
            >
              <Plus size={18} /> Create New Project
            </button>
          </div>
        </div>

        {/* Join by Room Code Card */}
        <div
          className="card card-dark p-3 p-md-4 mb-5"
          style={{
            background: 'linear-gradient(135deg, rgba(25, 19, 41, 0.95), rgba(18, 13, 31, 0.95))',
            borderColor: 'var(--border-color)'
          }}
        >
          <div className="row align-items-center">
            <div className="col-md-7 mb-3 mb-md-0">
              <div className="d-flex align-items-center gap-2 fw-semibold" style={{ color: 'var(--accent-purple)' }}>
                <Users size={18} /> Join Collaboration Session
              </div>
            </div>
            <div className="col-md-5">
              <form onSubmit={handleJoinRoom} className="d-flex gap-2">
                <input
                  type="text"
                  className="form-control form-control-purple font-mono text-uppercase shadow-none"
                  placeholder="e.g. CC-6RV69M"
                  value={joinCode}
                  onChange={(e) => setJoinCode(e.target.value)}
                  maxLength={15}
                />
                <button
                  type="submit"
                  className="btn btn-outline-purple d-flex align-items-center gap-1 px-3 text-nowrap"
                  disabled={joining || !joinCode.trim()}
                >
                  {joining ? <span className="spinner-border spinner-border-sm" /> : <ArrowRight size={16} />}
                  <span>Join</span>
                </button>
              </form>
            </div>
          </div>
        </div>

        {/* Projects Section Header */}
        <div className="d-flex flex-column flex-md-row align-items-md-center justify-content-between gap-3 mb-4">
          <div>
            <h4 className="fw-bold text-white mb-1">My Coding Projects</h4>
            <span className="small" style={{ color: 'var(--text-secondary)' }}>
              {projects.length} {projects.length === 1 ? 'project' : 'projects'} saved in MySQL
            </span>
          </div>

          <div style={{ maxWidth: 320 }}>
            <div className="input-group">
              <span className="input-group-text input-group-text-purple">
                <Search size={16} />
              </span>
              <input
                type="text"
                className="form-control form-control-purple form-control-purple-appended shadow-none"
                placeholder="Search projects..."
                value={search}
                onChange={(e) => setSearch(e.target.value)}
              />
            </div>
          </div>
        </div>

        {/* Projects Grid */}
        {loading ? (
          <div className="text-center py-5">
            <div className="spinner-border" style={{ color: 'var(--primary-purple)' }} role="status">
              <span className="visually-hidden">Loading projects...</span>
            </div>
            <p className="small mt-2" style={{ color: 'var(--text-secondary)' }}>Loading your projects...</p>
          </div>
        ) : filteredProjects.length === 0 ? (
          <div className="card card-dark p-5 text-center">
            <FolderCode size={48} className="mx-auto mb-3" style={{ color: 'var(--secondary-purple)', opacity: 0.5 }} />
            <h5 className="text-white mb-3">
              {search ? 'No projects match your search' : 'No projects yet'}
            </h5>
            {search && (
              <p className="small mb-4" style={{ color: 'var(--text-secondary)' }}>
                Try searching with different keywords.
              </p>
            )}
            {!search && (
              <button
                className="btn btn-purple-gradient btn-sm px-4 mx-auto d-inline-flex align-items-center gap-2"
                onClick={() => setShowCreateModal(true)}
              >
                <Plus size={16} /> Create Project
              </button>
            )}
          </div>
        ) : (
          <div className="row g-4">
            {filteredProjects.map((project) => (
              <div key={project.id} className="col-md-6 col-lg-4">
                <div
                  className="card card-dark h-100 p-4 d-flex flex-column cursor-pointer"
                  style={{ cursor: 'pointer' }}
                  onClick={() => navigate(`/editor/${project.id}`)}
                >
                  <div className="d-flex align-items-start justify-content-between mb-3">
                    <div
                      className="p-2 rounded-3 d-inline-flex align-items-center justify-content-center"
                      style={{
                        background: 'rgba(139, 92, 246, 0.15)',
                        border: '1px solid rgba(139, 92, 246, 0.3)',
                        color: 'var(--accent-purple)'
                      }}
                    >
                      <Code size={22} />
                    </div>
                    <div className="dropdown" onClick={(e) => e.stopPropagation()}>
                      <button
                        className="btn btn-sm btn-link p-1 text-muted hover-danger"
                        title="Delete project"
                        onClick={(e) => handleDeleteProject(e, project.id, project.name)}
                      >
                        <Trash2 size={16} />
                      </button>
                    </div>
                  </div>

                  <h5 className="text-white fw-bold mb-2 text-truncate" title={project.name}>
                    {project.name}
                  </h5>

                  <p className="small mb-4 flex-1" style={{ color: 'var(--text-secondary)', minHeight: 40 }}>
                    {project.description || 'No description provided.'}
                  </p>

                  <div
                    className="pt-3 d-flex align-items-center justify-content-between small border-top"
                    style={{ borderColor: 'var(--border-subtle)', color: 'var(--text-muted)' }}
                  >
                    <div className="font-mono" style={{ color: 'var(--secondary-purple)' }}>
                      <span>{project.fileCount || 1} {project.fileCount === 1 ? 'file' : 'files'}</span>
                    </div>
                    <div className="d-flex align-items-center gap-1">
                      <Clock size={13} />
                      <span>{formatDate(project.updatedAt || project.createdAt)}</span>
                    </div>
                  </div>
                </div>
              </div>
            ))}
          </div>
        )}
      </main>

      <Footer />

      {/* Create Project Modal */}
      <CreateProjectModal
        show={showCreateModal}
        onClose={() => setShowCreateModal(false)}
        onSubmit={handleCreateProject}
        loading={creating}
      />
    </div>
  );
};
