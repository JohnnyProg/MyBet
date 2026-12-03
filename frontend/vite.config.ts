import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// The UI only ever calls /api/bet/** and /api/wallet/** on its own origin (no CORS needed).
// In production Nginx routes them (see nginx.conf); in `npm run dev` this proxy does the same,
// forwarding to the services running on the host. Override the targets with BET_API / WALLET_API.
const betApi = process.env.BET_API ?? 'http://localhost:8082';
const walletApi = process.env.WALLET_API ?? 'http://localhost:8083';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api/bet': { target: betApi, changeOrigin: true, rewrite: (path) => path.replace(/^\/api\/bet/, '') },
      '/api/wallet': { target: walletApi, changeOrigin: true, rewrite: (path) => path.replace(/^\/api\/wallet/, '') },
    },
  },
});
