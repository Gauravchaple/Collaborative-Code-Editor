import api from './api';

export const authService = {
  async register(fullName, email, password, confirmPassword) {
    const res = await api.post('/auth/register', {
      fullName,
      email,
      password,
      confirmPassword
    });
    return res.data;
  },

  async login(email, password) {
    const res = await api.post('/auth/login', {
      email,
      password
    });
    return res.data;
  },

  async getCurrentUser() {
    const res = await api.get('/users/me');
    return res.data;
  }
};
