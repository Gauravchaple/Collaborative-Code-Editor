import api from './api';

export const executionService = {
  async runCode(language, sourceCode, stdin = '', fileName = '') {
    const res = await api.post('/executions/run', {
      language,
      sourceCode,
      stdin,
      fileName
    });
    return res.data;
  }
};
