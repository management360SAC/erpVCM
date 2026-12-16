// vite.config.ts
import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  // Sin prefijo => también lee variables no-VITE_ del entorno (p. ej. las que pone Docker).
  const env = { ...loadEnv(mode, process.cwd(), ''), ...process.env }

  // Defaults = los valores previos, para que Docker siga funcionando sin configurar nada.
  const apiTarget = env.VITE_PROXY_TARGET || env.API_PROXY_TARGET || 'http://backend:8080'
  const allowedHosts = env.VITE_ALLOWED_HOSTS
    ? env.VITE_ALLOWED_HOSTS.split(',').map((h) => h.trim()).filter(Boolean)
    : ['crm.vcm.com.pe', 'localhost', '95.216.168.66']

  return {
    plugins: [react()],
    server: {
      host: '0.0.0.0',
      port: Number(env.VITE_PORT || 5173),
      allowedHosts,
      proxy: {
        '/api': {
          target: apiTarget, // por defecto, el nombre del servicio Docker
          changeOrigin: true,
          secure: false,
        },
      },
    },
  }
})
