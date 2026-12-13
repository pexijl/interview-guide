# Interview Guide Backend

IntGuide 的 Spring Boot 后端服务，提供认证与用户隔离、简历诊断、文字/语音模拟面试、知识库 RAG、面试日程、AI 供应商管理、对象存储和报告导出等能力。

## 技术栈

- Java 27
- Spring Boot 4.2
- Spring Security / JWT / RBAC
- Spring Data JPA / PostgreSQL / Flyway
- Spring AI 2.1
- Redis / Redisson
- RustFS / AWS S3 Java SDK
- WebSocket、SSE、SpringDoc OpenAPI
- Gradle、JUnit 5、Testcontainers

## 模块结构

```text
src/main/java/com/manbo/
├── common/          # 通用异常、错误码、配置与横切能力
├── infrastructure/  # AI、认证安全、加密、存储、限流、导出等基础设施
└── modules/         # auth、resume、interview、knowledgebase、ragchat、
                     # interviewschedule、voiceinterview、aiprovider 等业务模块
```

主要资源：

```text
src/main/resources/
├── application.yaml       # 应用与基础设施配置
├── db/migration/          # Flyway 数据库迁移脚本
└── logback-spring.xml     # 日志配置
```

## 环境要求

- JDK 27
- PostgreSQL 19（启用 pgvector）
- Redis 8+
- RustFS 或兼容 S3 的对象存储
- Docker / Docker Compose（推荐用于启动本地中间件）

## 本地启动

在仓库根目录启动中间件：

```bash
docker compose --env-file interview-guide/.env up -d
```

进入后端目录并准备环境变量：

```bash
cd interview-guide
cp .env.example .env
```

在 Windows PowerShell 中可使用：

```powershell
Copy-Item .env.example .env
```

至少配置以下密钥：

```bash
APP_CRYPTO_AES_KEY=<Base64 编码的 32 字节 AES 密钥>
APP_SECURITY_JWT_SECRET=<Base64 编码的 32 字节 JWT 密钥>
APP_SECURITY_ADMIN_USERNAME=admin
APP_SECURITY_ADMIN_PASSWORD=<管理员密码>
```

可以使用 OpenSSL 生成密钥：

```bash
openssl rand -base64 32
```

启动后端：

```bash
./gradlew bootRun
# Windows
.\gradlew.bat bootRun
```

默认地址：

- API：`http://localhost:8080`
- Swagger UI：`http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON：`http://localhost:8080/v3/api-docs`

## 数据库与中间件

应用启动时由 Flyway 执行数据库迁移，且 JPA 配置为 `ddl-auto: validate`。修改实体或表结构时，必须在 `src/main/resources/db/migration/` 新增递增版本的迁移脚本，不要依赖 Hibernate 自动建表。

主要环境变量包括：

| 分类 | 环境变量 |
| --- | --- |
| PostgreSQL | `POSTGRES_HOST`、`POSTGRES_PORT`、`POSTGRES_USER`、`POSTGRES_PASSWORD`、`POSTGRES_DB` |
| Redis | `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` |
| 安全与加密 | `APP_SECURITY_JWT_SECRET`、`APP_CRYPTO_AES_KEY`、`APP_SECURITY_ADMIN_USERNAME`、`APP_SECURITY_ADMIN_PASSWORD` |
| 对象存储 | `APP_STORAGE_ENDPOINT`、`APP_STORAGE_ACCESS_KEY`、`APP_STORAGE_SECRET_KEY`、`APP_STORAGE_BUCKET` |
| 跨域 | `APP_CORS_ALLOWED_ORIGINS` |
| AI 能力 | `APP_AI_DEFAULT_PROVIDER`、`APP_AI_DEFAULT_EMBEDDING_PROVIDER`、各供应商 `BASE_URL` / `API_KEY` / 模型变量 |

完整示例见 [.env.example](./.env.example)。

## AI 配置

AI 配置同时支持启动期环境变量和运行时管理：

- `SYSTEM` 作用域：仅管理员可写，作为系统级兜底配置
- `USER` 作用域：普通用户私有配置（BYOK）
- 能力类型：`CHAT`、`EMBEDDING`、`ASR`、`TTS`

供应商密钥必须经 AES-GCM 加密持久化；API 列表与详情只能返回掩码，不得记录或返回明文密钥。

普通用户不得配置 `OLLAMA` 或原生 `OLLAMA_CHAT` / `OLLAMA_EMBED` 协议。`USER` 作用域还会校验内网与回环地址，防止 SSRF。

## 测试与构建

运行完整后端测试：

```bash
./gradlew test
```

构建可执行 Jar：

```bash
./gradlew bootJar
```

常用产物目录：

- `build/libs/`：可执行或普通 Jar
- `build/reports/tests/test/`：测试报告

## 开发约束

- 所有业务数据必须校验当前登录用户归属，禁止水平越权。
- 数据库变更必须使用 Flyway，不直接修改已有迁移脚本。
- 日志和异常不得包含明文密钥、用户敏感正文或完整上游异常体。
- 保持异步任务、限流、对象存储和 AI 调用的租户隔离边界。
- 提交遵循 Conventional Commits，例如 `feat(interview): 新增面试报告导出`。
