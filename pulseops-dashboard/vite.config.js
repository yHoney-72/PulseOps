import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'
import { env } from 'node:process'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    restoreMocks: true,
  },
  server: {
    proxy: {
      '/api': {
        target: env.PULSEOPS_SERVER_URL || 'http://localhost:8084',
        changeOrigin: true,
      },
    },
  },
})
