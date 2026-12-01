import { defineConfig } from 'vite';

export default defineConfig({
  server: {
    proxy: {
      '/api/wiki-con-finder': 'http://127.0.0.1:8080',
    },
  },
});
