import { defineConfig } from 'vite'

export default defineConfig(({ mode }) => ({
  base: './',
  build: {
    target: 'es2020',
    sourcemap: false,
    rollupOptions: mode === 'template' ? {
      input: { platformer: 'index.html', scenarios: 'scenarios.html', dustRun: 'dust-run.html' },
    } : undefined,
  },
}))
