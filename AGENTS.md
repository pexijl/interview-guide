# AGENTS.md

本文件为在 `IntGuide` 仓库中协作的 AI Coding Agent 与开发者提供工程约定、构建命令与架构红线。

---

## 1. 仓库结构

- `interview-guide/` — Spring Boot 后端（Java 27、Spring Boot 4.2、Spring AI 2.1、Gradle）
- `interview-guide-web/` — React 前端（React 19、TypeScript 7、Vite 8、Tailwind CSS 4、pnpm 12）
- `docker/postgres/init.sql` — PostgreSQL 初始化脚本
- `compose.yaml` / `compose.override.yaml.example` / `compose.prod.yaml.example` — 中间件与生产环境容器编排
- `docs/PRD.md` — 现状基线产品需求文档（M1~M8）
- `README.md` — 项目总览与快速开始

---

## 2. 构建、检查与测试命令

### 后端（`interview-guide/`）

```bash
./gradlew test           # 运行单测与集成测试（Windows: .\gradlew.bat test）
./gradlew bootJar        # 打包可执行 Jar
./gradlew bootRun        # 本地启动后端（默认 :8080）
```

### 前端（`interview-guide-web/`）

```bash
pnpm run lint            # Oxlint 静态检查
pnpm run typecheck       # TypeScript 类型检查（tsc -b）
pnpm run build           # 生产构建（tsc -b && vite build）
pnpm run test:e2e        # 运行 Playwright E2E 测试
# 单模块逻辑单测见 package.json 中的 test:* 脚本（基于 node --test）
```

### 容器编排（根目录）

```bash
# 本地开发中间件（Postgres / Redis / RustFS）
docker compose --env-file interview-guide/.env up -d

# 生产全栈构建与启动
docker compose -f compose.yaml -f compose.prod.yaml --env-file interview-guide/.env up -d --build
```

---

## 3. 核心架构与开发红线

### 后端（`interview-guide/src/main/java/com/manbo/`）

- **模块划分**：
  - `common/`：`BusinessException` 与分段 `ErrorCode`（2xxx 简历 / 3xxx 面试 / 4xxx 存储 / 5xxx 导出 / 6xxx 知识库 / 7xxx AI / 8xxx 限流 / 9xxx 日程 / 10xxx 语音 / 11xxx 配置管理）。
  - `infrastructure/`：AI 多协议适配与运行时（`AiConfigResolver`、`AiClientFactory`、`ModelBuildContext`、`AiExceptionTranslator`）、AES-GCM 加密、JWT + RBAC 安全、S3 存储、限流。
  - `modules/`：业务模块（`auth`、`resume`、`interview`、`knowledgebase`、`ragchat`、`interviewschedule`、`voiceinterview`、`aiprovider` 等）。
- **数据库变更必须走 Flyway**：
  - `application.yaml` 配置了 `spring.jpa.hibernate.ddl-auto: validate`。
  - 任何表结构变更都必须在 `interview-guide/src/main/resources/db/migration/` 新增递增版本的 SQL 迁移脚本（当前已有 `V1`~`V7`）。
- **严格租户隔离与权限边界**：
  - 业务数据归属当前登录用户（`CurrentUserContext`），所有读写操作必须校验资源归属，禁止水平越权。
  - AI 配置区分 `SYSTEM`（仅 `ADMIN` 可写）与 `USER`（BYOK 私有）。`AiVendorType.OLLAMA` 及 `OLLAMA_CHAT` / `OLLAMA_EMBED` 协议仅允许 `SYSTEM` 作用域配置；`USER` 作用域禁止访问内网/回环地址以防 SSRF。
- **密钥与日志安全**：
  - 供应商 API Key 必须经 `AesGcmCryptoService` 加密落盘，列表与详情仅返回掩码 `api_key_mask`。
  - 严禁在日志或异常响应中打印明文密钥、用户敏感正文或完整上游异常体。

### 前端（`interview-guide-web/src/`）

- 路由与懒加载页面集中维护在 `src/App.tsx` 与 `src/constants/routes.ts`，受 `ErrorBoundary`、`Suspense` 与 `ProtectedRoute` 保护。
- 视觉规范与令牌定义在 `interview-guide-web/design/`，新增 UI 优先复用 `src/components/ui/` 与既有令牌。
- 页面的纯计算/状态转换逻辑建议抽离到同目录 `<name>.ts` 并配 `<name>.test.ts`（使用 `node --test` 验证）。
- 生产环境 `nginx.conf` 将 `/api/` 与 `/ws/` 代理至 `http://app:8080`，调整 Compose 编排时须保持后端服务名为 `app`。

---

## 4. 修改与提交规范

- **改完必验**：
  - 修改后端代码后至少运行受影响的 `./gradlew test`；修改前端代码后至少运行 `pnpm run lint`、`pnpm run typecheck` 及相关单测。
- **敏感文件保护**：
  - 禁止提交 `.env`、`docker/volumes/` 及包含真实密钥的文件；调整生产编排模板时修改 `compose.prod.yaml.example`。
- **文档同步**：
  - 新增/变更模块、接口契约或环境变量时，同步更新 `interview-guide/.env.example`、`README.md` 或 `docs/PRD.md`。
- **Commit 风格**：
  - 遵循 Conventional Commits，格式为 `<type>(<scope>): <简短中文描述>`（如 `feat(...)`、`fix(...)`、`refactor(...)`、`docs(...)`、`chore(...)`）。
