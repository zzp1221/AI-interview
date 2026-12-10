# AI Interview

AI 模拟面试与求职练习平台。后端使用 Java 21、Spring Boot、Spring AI 和 Maven，前端使用 React、TypeScript 和 Vite。PostgreSQL 和 pgvector 保存业务数据与知识库向量，Redis 运行异步任务，RustFS 保存上传文件。

## 功能

- 简历上传、异步分析、重试和 PDF 报告导出
- 简历与岗位描述驱动的文字面试、答题进度恢复和逐题评估
- 语音面试、断线续接和评估报告
- 面试邀约解析、日历改期和日程管理
- 知识库文档索引、带来源的流式问答、题库生成和专项练习
- 个人聊天模型设置和连接测试

## 配置

复制 [.env.example](.env.example) 为 `.env`。Windows 可用 `Copy-Item .env.example .env`，macOS 和 Linux 可用 `cp .env.example .env`。

| 变量 | 用途 |
| --- | --- |
| `AI_BAILIAN_API_KEY` | 默认聊天模型、知识库向量化和千问语音所用的百炼密钥 |
| `POSTGRES_PASSWORD` | PostgreSQL 密码 |
| `APP_STORAGE_ACCESS_KEY`、`APP_STORAGE_SECRET_KEY` | RustFS 账号。Compose 将同一组值传给后端和存储服务 |
| `APP_STORAGE_BUCKET` | 上传文件使用的桶，缺省为 `interview-guide` |
| `RUSTFS_RPC_SECRET` | Compose 内置 RustFS 所需的内部密钥 |
| `APP_AUTH_TOKEN_SECRET` | 登录 Cookie 的签名密钥，至少 32 字节。留空时每次启动会重新生成 |
| `APP_AI_PROVIDER_ENCRYPTION_KEY` | 个人模型凭据的加密密钥，开启个人模型设置时配置，并在重启后沿用 |
| `APP_VOICE_QWEN_ASR_ENABLED`、`APP_VOICE_QWEN_TTS_ENABLED` | 设为 `true` 启用对应的语音识别和语音合成能力 |

可分别运行 `openssl rand -hex 32` 为 RustFS、登录签名和模型凭据生成独立的随机密钥。

项目改用服务端登录 Cookie，升级后需重新登录。曾在 Git 历史中使用的真实第三方密钥和存储凭据需要在对应服务中轮换。

## 本地开发

安装 JDK 21、Maven 3.9、Node.js 20+、pnpm 10.26.2 和 Docker Compose。启动三个依赖和存储桶初始化任务。

```sh
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d postgres redis rustfs rustfs-init
docker compose -f docker-compose.yml -f docker-compose.dev.yml wait rustfs-init
```

PostgreSQL、Redis 和 RustFS API 绑定本机 `5432`、`6379` 和 `9000` 端口，RustFS 控制台位于 `http://localhost:9001`。使用已有依赖时，配置对应的连接参数，在 PostgreSQL 中启用 pgvector，并在 S3 兼容存储中创建配置的桶。

Compose 自动读取 `.env`。在宿主机启动 Maven 时，先将其中的变量导入当前终端或 IDE 的运行环境。

```powershell
# PowerShell，适用于示例中的 KEY=VALUE 格式
Get-Content .env | ForEach-Object {
    if ($_ -match '^([A-Z][A-Z0-9_]*)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
    }
}
mvn spring-boot:run
```

```sh
# Bash 或 Zsh，使用 Bash 兼容的环境变量文件
set -a
source ./.env
set +a
mvn spring-boot:run
```

在另一个终端启动前端。Vite 会将后端请求代理到本机的 `8081` 端口。

```sh
cd frontend
pnpm install --frozen-lockfile
pnpm dev
```

打开 [http://localhost:5173](http://localhost:5173)，注册账号后即可进入应用。

## 容器部署

```sh
docker compose up -d --build
docker compose ps
```

页面默认位于 [http://localhost:8080](http://localhost:8080)。修改 `FRONTEND_PORT` 可更换宿主机端口并同步更新 `CORS_ALLOWED_ORIGINS`。PostgreSQL、Redis 和 RustFS 通过命名卷保留数据。Compose 用临时初始化容器创建配置的存储桶，再启动后端。

对外提供服务时，用 HTTPS 反向代理转发至本机的前端端口。将 `CORS_ALLOWED_ORIGINS` 设为公开页面的 HTTPS 来源，并使用独立的生产数据库与存储凭据。反向代理需保留 Host、覆写 `X-Forwarded-Proto`、支持 WebSocket 升级并允许 SSE 持续传输。以下是外层 Nginx 的代理设置，可放入已配置 TLS 的 `server` 块。

```nginx
location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection $interview_connection;
    proxy_buffering off;
    proxy_read_timeout 300s;
    client_max_body_size 50M;
}
```

将连接头映射放在同一 Nginx 的 `http` 块内。

```nginx
map $http_upgrade $interview_connection {
    default upgrade;
    '' close;
}
```

## 构建与测试

```sh
mvn test
mvn package
cd frontend
pnpm build
```

## 母版对比

本次对照上游 `0b87c4a`，沿用现有账号和数据归属设计，继续使用 Java 21 和 Maven。

| 模块 | 本次补齐 | 与母版仍有的差异 |
| --- | --- | --- |
| 简历 | 失败状态、任务自动恢复、重新分析 | 模型由用户保存的默认设置选择 |
| 文字面试 | 保存答题进度、出题请求去重、十个方向预设、按题号评分 | 通过已上传简历开始 |
| 语音面试 | 同源连接、断线续接、共享评分和逐题报告 | 千问识别与合成，当前使用最近会话窗口提供上下文 |
| 面试日程 | 规则和 AI 解析、日历拖拽、自动更新过期状态 | 现有日历组件与母版不同 |
| 知识库 | 多轮检索、来源标注、流式中断保存、题库管理与练习 | 题库练习使用主问题，向量化使用站点配置 |
| 模型设置 | 用户级加密凭据、固定服务商、默认聊天模型 | 向量索引原子换模、DeepSeek 语音合成仍待补齐 |

## 来源与许可证

本项目基于 Snailclimb 的面试平台实现进行改造，沿用其 AGPL-3.0 许可证。通过网络提供修改后的系统时，应向使用者提供该部署版本的对应源码。 [上游仓库](https://github.com/Snailclimb/interview-guide) · [许可证](LICENSE)
