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
                    // 函数形式，类型安全且逻辑更灵活
                    manualChunks(id: string) {
                        if (id.includes('node_modules')) {
                            // 优先匹配更具体的包，避免被 'react' 前缀截胡
                            if (id.includes('react-syntax-highlighter')) {
                                return 'syntax-highlighter'
                            }
                            if (id.includes('framer-motion') || id.includes('lucide-react')) {
                                return 'ui-vendor'
                            }
                            if (
                                id.includes('react-router-dom') ||
                                id.includes('react-dom') ||
                                id.includes('/react/')
                            ) {
                                return 'react-vendor'
                            }
                        }
                    },
                },
            },
        },
        server: {
            host: '0.0.0.0',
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
            sourcemapIgnoreList: (relativeSourcePath) => {
                return relativeSourcePath.includes('node_modules/.pnpm/@ricky0123+vad-web');
            },
        },
    }
});