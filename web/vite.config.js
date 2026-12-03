import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 产物直接落进 jar 的 resources/web；开发时用 18085 的后端
export default defineConfig({
  plugins: [vue()],
  build: {
    outDir: 'dist',
    assetsDir: 'assets',
    sourcemap: false,
    chunkSizeWarningLimit: 300
  },
  server: {
    port: 5173,
    proxy: {
      '/api': { target: 'http://127.0.0.1:18085', changeOrigin: true }
    }
  }
})
