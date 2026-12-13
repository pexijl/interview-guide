# IntGuide — 智能 AI 面试准备平台

> **项目说明**：本项目 Fork 自上游开源项目 [Snailclimb/interview-guide](https://github.com/Snailclimb/interview-guide)，在其基础上进行了架构重构与全栈功能扩展（如多用户隔离与 RBAC、BYOK 多供应商 AI 配置中心、实时语音面试、个人知识库专项题库、面试日程解析与 `.ics` 导出等）。

IntGuide 是一款面向求职者的全流程智能 AI 面试准备平台，以大语言模型（LLM）、向量检索（RAG）与实时语音交互为核心，打通 **「简历诊断 → 模拟面试（文字 / 语音）→ 个人知识库与专项题库 → 面试日程管理 → 统一评估复盘」** 的个人备考闭环，支持多用户数据隔离与个人自带密钥（BYOK）的模型调度。

> 详细产品需求与业务状态流转见 [docs/PRD.md](./docs/PRD.md)。

---

## 核心功能

- **认证与数据隔离**：基于 JWT + RBAC（`USER` / `ADMIN`）实现多用户严格私有隔离，支持启动时自动初始化管理员账号。
- **简历管理与 AI 诊断**：支持 PDF / DOCX / DOC / TXT / MD 上传与去重，异步生成多维度评分与优化建议，支持导出 PDF 报告并一键发起模拟面试。
- **文字模拟面试**：内置 10 个岗位/专项 Skill 方向并支持粘贴 JD 定制考察维度，支持断点续答、历史去重、多轮追问与异步评估报告（可导出 PDF）。
- **实时语音面试**：基于 WebSocket 实现实时 ASR、流式 LLM 与句子级并发 TTS，支持分阶段流程控制（`INTRO` / `TECH` / `PROJECT` / `HR`）、服务端 VAD 与回声防护。
- **个人知识库与 RAG 问答**：文档自动分块与异步向量化（pgvector），支持单/多知识库联合检索、SSE 流式回答与多会话管理。
- **知识库专项题库**：基于个人知识库异步生成题目与追问，支持题库状态流转（草稿 / 启用 / 归档 / 失效）、严格容量校验与专项面试复盘。
- **面试日程管理**：支持粘贴飞书 / 腾讯会议 / Zoom 等面试邀请文本，通过「规则 + AI」双引擎解析排期，提供日/周/月视图、状态追踪与单场 `.ics` 日历导出。
- **AI 配置中心**：统一调度 `CHAT` / `EMBEDDING` / `ASR` / `TTS` 四类能力，支持系统级兜底配置（`ADMIN`）与个人私有 BYOK 配置（`USER`）、供应商预设、远程模型发现批量导入与在线连通性测试。

---

## 技术栈

| 层级 | 技术选型 |
| --- | --- |
| **后端** | Java 27、Spring Boot 4.2、Spring AI 2.1、Spring Security、Spring Data JPA、Flyway、Redisson、Apache Tika、iText 9、DashScope SDK、SpringDoc OpenAPI |
| **前端** | React 19、TypeScript 7、Vite 8、Tailwind CSS 4、React Router 7、Framer Motion、Recharts、React Big Calendar、React Virtuoso、Oxlint、Playwright |
| **基础设施** | PostgreSQL 19（`pgvector/pgvector:pg19`）、Redis 8.8（缓存 / 限流 / Redis Stream 异步任务）、RustFS 1.0（S3 兼容对象存储） |

---

## 目录结构

```text
IntGuide/
├── compose.yaml                     # 基础中间件编排（PostgreSQL / Redis / RustFS）
├── compose.override.yaml.example    # 本地开发端口映射与数据卷示例
├── docker/postgres/init.sql         # 数据库初始化脚本
├── docs/PRD.md                      # 现状基线产品需求文档
├── interview-guide/                 # Spring Boot 后端工程（Gradle）
└── interview-guide-web/             # React + Vite 前端工程（pnpm）
```

---

## 快速开始（本地开发）

### 1. 环境准备

- **JDK 27**
- **Node.js 22+** 与 **pnpm 12**（`packageManager: pnpm@12.26.0`）
- **Docker** 与 **Docker Compose**

### 2. 配置环境变量与开发 Compose 文件

在项目根目录执行：

```bash
# 1) 复制后端环境变量模板
cp interview-guide/.env.example interview-guide/.env

# 2) 复制本地开发 compose 覆盖配置（映射本地端口与挂载数据卷）
cp compose.override.yaml.example compose.override.yaml
```

编辑 `interview-guide/.env`，至少补齐以下必填项：

```bash
# 生成两条 256 位 Base64 密钥（分别填入 APP_CRYPTO_AES_KEY 与 APP_SECURITY_JWT_SECRET）
openssl rand -base64 32
```

- `APP_CRYPTO_AES_KEY`：AI 供应商 API Key 加密密钥（必填）
- `APP_SECURITY_JWT_SECRET`：JWT 签名密钥（必填）
- `APP_SECURITY_ADMIN_USERNAME` / `APP_SECURITY_ADMIN_PASSWORD`：首次启动自动初始化的管理员账号（默认 `admin` / `interviewguide`）
- 按需填写至少一组 AI 模型配置（阿里云、火山引擎、腾讯云、DeepSeek 或本地 Ollama），也可启动后在页面 **AI 配置中心** 中动态配置。

### 3. 启动基础中间件

在项目根目录启动 PostgreSQL（pgvector）、Redis 与 RustFS：

```bash
docker compose --env-file interview-guide/.env up -d
```

默认本地端口映射：
- PostgreSQL：`127.0.0.1:5432`
- Redis：`127.0.0.1:6379`
- RustFS API / Console：`127.0.0.1:9000` / `127.0.0.1:9001`

### 4. 启动后端服务

```bash
cd interview-guide
./gradlew bootRun
# Windows PowerShell: .\gradlew.bat bootRun
```

后端默认监听 `http://localhost:8080`，启动时会自动执行 Flyway 迁移并初始化默认管理员账号。
接口文档（Swagger UI）：`http://localhost:8080/swagger-ui/index.html`

### 5. 启动前端应用

新开终端，在 `interview-guide-web/` 目录下执行：

```bash
cd interview-guide-web
pnpm install
pnpm run dev
```

浏览器访问 `http://localhost:5173`（Vite 已自动将 `/api` 与 `/ws` 代理至 `http://localhost:8080`）。

---

## 常用开发与测试命令

### 后端（`interview-guide/`）

```bash
./gradlew test           # 运行单元测试与集成测试
./gradlew bootJar        # 构建可执行 Jar
```

### 前端（`interview-guide-web/`）

```bash
pnpm run lint            # Oxlint 静态检查
pnpm run typecheck       # TypeScript 类型检查
pnpm run build           # 生产构建（tsc -b && vite build）
pnpm run test:e2e        # 运行 Playwright E2E 测试
```

### 停止中间件

```bash
# 停止容器并保留数据卷
docker compose --env-file interview-guide/.env down

# 停止容器并清理数据卷
docker compose --env-file interview-guide/.env down -v
```

---

## 上游仓库与开源协议

- 上游原仓库：[Snailclimb/interview-guide](https://github.com/Snailclimb/interview-guide)
- 本仓库（Fork）：[pexijl/interview-guide](https://github.com/pexijl/interview-guide)
- 上游许可证：[GNU AGPL v3.0](https://github.com/Snailclimb/interview-guide/blob/master/LICENSE)

如上游有更新需要同步，可执行：

```bash
git fetch upstream
git merge upstream/master
```

本项目为上游衍生项目，遵循上游 **AGPL-3.0** 协议：根目录需保留对应的 `LICENSE` 文件，分发或通过网络提供服务时需保留版权与许可证声明，并按协议要求开放对应源代码。
