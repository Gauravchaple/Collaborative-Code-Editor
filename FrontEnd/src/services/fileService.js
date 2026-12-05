import api from './api';

export const fileService = {
  async getProjectFiles(projectId) {
    const res = await api.get(`/projects/${projectId}/files`);
    return res.data;
  },

  async getFile(id) {
    const res = await api.get(`/files/${id}`);
    return res.data;
  },

  async createFile(projectId, fileName, language, content = '', filePath = '', isDirectory = false) {
    const res = await api.post(`/projects/${projectId}/files`, {
      fileName,
      language: isDirectory ? 'folder' : language,
      content,
      filePath,
      isDirectory
    });
    return res.data;
  },

  async updateFile(id, content) {
    const res = await api.put(`/files/${id}`, { content });
    return res.data;
  },

  async renameFile(id, newFileName) {
    const res = await api.patch(`/files/${id}/rename`, { newFileName });
    return res.data;
  },

  async moveFile(id, targetDirectory) {
    const res = await api.patch(`/files/${id}/move`, { targetDirectory });
    return res.data;
  },

  async deleteFile(id) {
    const res = await api.delete(`/files/${id}`);
    return res.data;
  }
};
