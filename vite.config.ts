import { fileURLToPath, URL } from 'node:url'
import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { unlinkSync, existsSync } from 'node:fs'
import { resolve } from 'node:path'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  return {
    plugins: [vue(), { name: 'exclude-demo-worker', closeBundle() { const file = resolve('dist/mockServiceWorker.js'); if (mode !== 'demo' && existsSync(file)) unlinkSync(file) } }],
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    server: {
      proxy: {
        '/api': { target: env.BACKEND_PROXY_TARGET || 'http://127.0.0.1:18080', changeOrigin: true },
        '/integrations': { target: env.GATEWAY_PROXY_TARGET || 'http://127.0.0.1:18081', changeOrigin: true },
      },
    },
    build: { sourcemap: false, chunkSizeWarningLimit: 300 },
  }
})
