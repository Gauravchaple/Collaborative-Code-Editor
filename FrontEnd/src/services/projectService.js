import api from './api';

export const projectService = {
  async getProjects() {
    const res = await api.get('/projects');
    return res.data;
  },

  async getProject(id) {
    const res = await api.get(`/projects/${id}`);
    return res.data;
  },

  async createProject(name, description) {
    const res = await api.post('/projects', { name, description });
    return res.data;
  },

  async updateProject(id, name, description) {
    const res = await api.put(`/projects/${id}`, { name, description });
    return res.data;
  },

  async deleteProject(id) {
    const res = await api.delete(`/projects/${id}`);
    return res.data;
  }
};
