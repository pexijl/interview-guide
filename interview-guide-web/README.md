# Interview Guide Web

IntGuide 的 React 前端工程，提供登录与工作台、简历诊断、文字/语音模拟面试、面试复盘、知识库、RAG 问答、面试日程和 AI 配置中心。

## 技术栈

- React 19
- TypeScript 7
- Vite 8
- React Router 7
- Tailwind CSS 4
- Framer Motion
- Recharts
- React Big Calendar
- React Virtuoso
- Oxlint
- Playwright

## 环境要求

- Node.js 22+
- pnpm 12
- 后端服务运行在 `http://localhost:8080`

## 本地启动

```bash
pnpm install
pnpm run dev
```

浏览器访问 `http://localhost:5173`。

Vite 开发服务器会代理以下请求：

- `/api/*` → `http://localhost:8080`
- `/ws/*` → `http://localhost:8080`

可通过环境变量覆盖后端代理目标：

```bash
VITE_API_PROXY_TARGET=http://localhost:8080 pnpm run dev
```

Windows PowerShell：

```powershell
$env:VITE_API_PROXY_TARGET="http://localhost:8080"
pnpm run dev
```

## 目录结构

```text
src/
├── api/          # 后端 REST 与流式接口封装
├── components/   # 布局、业务组件与通用 UI
├── constants/    # 路由等常量
├── context/      # Auth 等全局上下文
├── hooks/        # 可复用业务与状态 Hook
├── pages/        # 页面级组件
├── styles/       # 页面与主题样式
├── types/        # TypeScript 类型
└── utils/        # 纯计算与工具函数

e2e/              # Playwright E2E 测试
design/           # 产品与设计令牌文档
public/           # 静态资源与音频 Worklet
```

路由与懒加载页面集中维护在 `src/App.tsx` 和 `src/constants/routes.ts`。页面外层受全局错误边界、`Suspense` 和登录保护路由约束。

## 常用命令

```bash
pnpm run lint                 # Oxlint 静态检查
pnpm run lint:fix             # 自动修复可处理的检查项
pnpm run typecheck            # TypeScript 类型检查
pnpm run build                # 类型检查并生成生产构建
pnpm run preview              # 本地预览生产构建
```

## 测试

运行 Node 内置测试框架编写的单模块逻辑测试：

```bash
pnpm run test:voice-url
pnpm run test:interview-history
pnpm run test:question-generation
pnpm run test:interview-capacity
pnpm run test:interview-entry
pnpm run test:home-dashboard
pnpm run test:resume-diagnosis
pnpm run test:interview-hub
pnpm run test:interview-review
pnpm run test:interview-schedule
pnpm run test:knowledge-base
pnpm run test:specialized-interview
pnpm run test:knowledge-qa
pnpm run test:layout-sidebar
pnpm run test:model-settings
pnpm run test:batch-upload
```

运行 Playwright E2E 测试：

```bash
pnpm run test:e2e

# 常用分组
pnpm run test:e2e:voice
pnpm run test:e2e:batch-upload
```

首次使用 Playwright 时需要安装浏览器：

```bash
pnpm exec playwright install
```

## 生产构建与容器

执行生产构建：

```bash
pnpm run build
```

构建产物位于 `dist/`。容器使用 Nginx 提供静态资源，并将：

- `/api/*` 代理到后端服务 `app:8080`
- `/ws/*` 代理到后端服务 `app:8080`（支持 WebSocket 升级）
- 流式 RAG 与知识问答接口关闭缓冲和缓存

Nginx 配置见 [nginx.conf](./nginx.conf)，构建与启动方式见仓库根目录的 Compose 配置。

## 开发约束

- 优先复用 `src/components/ui/` 与设计令牌，新增页面遵循既有视觉与交互规范。
- 页面纯计算、状态转换逻辑应抽离到同目录的 `<name>.ts`，并配套 `<name>.test.ts`。
- API 地址统一通过现有封装使用相对路径，不在业务组件中硬编码生产域名。
- 语音和流式接口应保持与代理配置一致，避免浏览器直接绕过后端代理。
- 提交遵循 Conventional Commits，例如 `feat(web): 新增面试日程日历视图`。
