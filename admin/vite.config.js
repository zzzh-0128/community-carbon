import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: { proxy: { '/api': process.env.CARBON_API_ORIGIN || 'http://127.0.0.1:8080' } }
})
