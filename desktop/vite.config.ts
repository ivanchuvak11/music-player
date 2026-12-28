import { defineConfig, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';
import { createStreamHandler, createYtHandler } from './launcher/audioProxyCore.mjs';

function localAudioProxyPlugin(): Plugin {
  const handleYt = createYtHandler();
  const handleStream = createStreamHandler();

  return {
    name: 'local-audio-proxy',
    configureServer(server) {
      server.middlewares.use('/local-proxy/yt', (req, res) => {
        const reqUrl = new URL(req.url || '', 'http://127.0.0.1');
        handleYt(req, reqUrl, res);
      });

      server.middlewares.use('/local-proxy/stream', (req, res) => {
        const reqUrl = new URL(req.url || '', 'http://127.0.0.1');
        void handleStream(req, reqUrl, res);
      });
    },
  };
}

export default defineConfig({
  plugins: [react(), localAudioProxyPlugin()],
  clearScreen: false,
  server: {
    port: 5173,
    strictPort: true,
    host: '127.0.0.1',
  },
  build: {
    outDir: 'dist',
    target: 'es2022',
  },
});
