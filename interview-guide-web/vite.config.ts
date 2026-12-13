import {defineConfig, loadEnv} from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from "@tailwindcss/vite";

// https://vitejs.dev/config/
export default defineConfig(({mode}) => {
    const env = loadEnv(mode, process.cwd(), '')
    const apiProxyTarget = env.VITE_API_PROXY_TARGET || 'http://localhost:8080'

    return {
        plugins: [
            tailwindcss(),
            react(),
        ],
        optimizeDeps: {
            exclude: ['onnxruntime-web']
        },
        build: {
            rolldownOptions: {
                output: {
                    codeSplitting: {
                        groups: [
                            {
                                name: 'syntax-highlighter',
                                test: /node_modules[\\/]react-syntax-highlighter/,
                                priority: 20,
                            },
                            {
                                name: 'ui-vendor',
                                test: /node_modules[\\/](framer-motion|lucide-react)/,
                                priority: 15,
                            },
                            {
                                name: 'react-vendor',
                                test: /node_modules[\\/](react|react-dom|react-router-dom)/,
                                priority: 10,
                            },
                        ],
                    },
                },
            },
        },
        server: {
            host: 'localhost',
            port: 5173,
            proxy: {
                '/ws': {
                    target: apiProxyTarget,
                    ws: true,
                    changeOrigin: false,
                },
                '/api': {
                    target: apiProxyTarget,
                    changeOrigin: false,
                    configure(proxy) {
                        proxy.on('error', (_error, _request, response) => {
                            if (!response || !('writeHead' in response) || response.headersSent || response.writableEnded) return;
                            response.writeHead(503, {'Content-Type': 'application/json; charset=utf-8'});
                            response.end(JSON.stringify({
                                code: 503,
                                message: '无法连接后端服务，请确认后端已启动后重试',
                                data: null,
                            }));
                        });
                    },
                },
            },
        },
    }
});