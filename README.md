# PDF Workbench

基于 Vue 3 和 Spring Boot 的 PDF 文档处理平台，提供阅读与批注、页面编排、格式转换、内容提取和文档保护。

## 功能

- PDF 连续预览、页码跳转、适应宽度和检索结果定位
- 文本提取与分页 TXT 下载、关键词及正则搜索
- 在指定页添加 PDF 文字便签；可在阅读器中打开下载结果并查看便签
- 多份 PDF 按文件顺序合并、按切分位置拆分、用缩略图重排和移除页面、按角度旋转保留页
- PNG、JPEG 按顺序组成 PDF；PDF 选定页以 144 DPI 转成 PNG 或 JPEG 并打包
- Word DOCX 转 PDF 保留页面、表格与嵌入图片的版式；PDF 可提取文字按页和段落导出为可编辑 DOCX
- 表格识别与 CSV 导出
- 图片及原始资源导出
- PDF 加密与权限设置
- 数字签名、验签和签名移除
- 文字及图片水印
- 元数据、书签、批注和 XMP 信息读取
- 文件库、阅读或页面编辑画布、工具目录；可用 Ctrl/Cmd + K 搜索工具
- 游客模式、账户会话和独立聊天记录
- AI 文档概览、问答、章节导航和历史会话

## 工作台

Vue 工作台按 [Stirling-PDF 工作台界面](https://www.stirling.com/images/changelog/editor-workbench.webp)的左侧文件栏、中央文档画布、右侧工具目录布局实现，使用本地品牌和本地 PDF API。打开的文件可在本次工作台会话中切换使用。处理生成新文件，不改写原件；PDF 结果可下载或在工作台继续打开。页面转换导出的是整页图像，图片提取工具导出的是 PDF 中嵌入的图像资源。

## 技术栈

| 层级 | 技术 |
|---|---|
| 前端 | Vue 3、TypeScript、Vite、PDF.js、原生 CSS 设计令牌 |
| 后端 | Java 21、Spring Boot、Apache PDFBox |
| 数据 | PostgreSQL、Redis、Elasticsearch |
| 异步任务 | RabbitMQ、独立 Worker |
| 文件存储 | SeaweedFS S3 |
| 网关 | Nginx |
| 部署 | Docker、Docker Compose |

## 目录

```text
backend/                 Spring Boot API、Worker、数据库迁移和测试
frontend/                Vue 应用和浏览器测试
Dockerfile               前后端多阶段构建
compose.yml              应用与中间件编排
nginx.conf               网关与静态资源配置
.env.example             环境变量模板
```

## 新前端 PRESS（frontend-v2）

`frontend-v2/` 是一次完整重写（React 19 + TypeScript + Vite），与 `frontend/`（Vue 3）并行保留，接口沿用同一套后端。

```text
npm --prefix frontend-v2 install
npm --prefix frontend-v2 run dev      # http://127.0.0.1:5174，/api 代理到 8080
npm --prefix frontend-v2 test         # Playwright 用例
```

设计语言、目录结构与接口对照见 [frontend-v2/README.md](frontend-v2/README.md)，决策记录见 `docs/plans/2026-11-21-press-frontend-rewrite.md`。

## 新版并行部署（Stirling）

新版入口为 [127.0.0.1:5182](http://127.0.0.1:5182)，原版仍使用 [127.0.0.1:5173](http://127.0.0.1:5173)。新版使用 Compose 项目 `pdf-workbench-stirling`、独立镜像标签、网络、数据卷和登录 Cookie；数据库和管理端口不对宿主机开放。新版应用镜像包含 LibreOffice Writer 及中西文字体。默认不启用 AI 模型，独立的模型密钥填写在 `STIRLING_AI_API_KEY`。

使用 Docker Compose 2.24.4 或以上版本。复制 `.env.stirling.example` 为 `.env.stirling.local`，填写新版凭据；发布构建可将 `STIRLING_IMAGE_TAG` 设为提交短哈希。

```text
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml build gateway web
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml up -d --no-build --wait gateway worker
```

仅停止新版并保留其数据：

```text
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml stop
```

## 原版 Docker 部署

安装 Docker Engine 和 Docker Compose，复制环境变量模板，填写随机密码和有效的 `AI_API_KEY`：

```text
cp .env.example .env
docker compose up --build -d
```

应用入口：<http://127.0.0.1:5173>

API 文档：<http://127.0.0.1:5173/swagger-ui.html>

| 本机管理入口 | 登录账户 | 密码变量 |
|---|---|---|
| [RabbitMQ](http://127.0.0.1:15672) | `workbench` | `RABBITMQ_PASSWORD` |
| [SeaweedFS](http://127.0.0.1:23646) | `admin` | `SEAWEED_ADMIN_PASSWORD` |
| [Kibana](http://127.0.0.1:15601) | `elastic` | `ELASTIC_PASSWORD` |

管理入口仅监听宿主机回环地址，勿通过公网隧道发布。Kibana 使用独立的 `kibana_system` 账户连接 Elasticsearch，不用于网页登录。

升级已有 RabbitMQ 数据卷时，首次重建前运行 `docker compose exec -T rabbitmq hostname`，将结果填入 `.env` 的 `RABBITMQ_NODE_HOSTNAME`，避免节点名变化后读不到原队列。在已有数据卷上修改 PostgreSQL、RabbitMQ 或 Elasticsearch 密码时，需先更新服务内账户，再重建容器使应用读取新密码。

修改 S3 凭据后，运行 `docker compose up -d --force-recreate --no-deps objects` 重新加载身份配置，再运行 `docker compose up -d` 更新应用的连接凭据。

```text
docker compose ps
docker compose logs -f web worker
docker compose down
```

PostgreSQL、Redis、Elasticsearch、RabbitMQ、对象文件和 AI 解析数据保存在 Docker 命名卷中。删除全部本地数据：

```text
docker compose down -v
```

## Maven / IDEA 本地开发

复制本地配置模板，并使其中的密码与 `.env` 保持一致：

```text
cp backend/config/application-local.yml.example backend/config/application-local.yml
docker compose up -d postgres redis rabbitmq elasticsearch objects objects-init
```

使用 Maven 启动 API 和 Worker：

```text
mvn -f backend/pom.xml spring-boot:run -Dspring-boot.run.arguments=--tasks.role=all
```

IDEA 可直接运行 `cn.edu.pdfworkbench.PdfWorkbenchApplication`，工作目录设置为项目根目录，程序参数设置为 `--tasks.role=all`。

启动前端开发服务器：

```text
npm --prefix frontend ci
npm --prefix frontend run dev
```

开发入口：<http://127.0.0.1:5173>

## 测试

```text
mvn -f backend/pom.xml test
npm --prefix frontend test
npm --prefix frontend run test:gateway
```

`test:gateway` 连接新版的 5182 端口，使用独立工作台数据。

## 配置

| 变量 | 用途 |
|---|---|
| `POSTGRES_PASSWORD` | PostgreSQL 密码 |
| `REDIS_PASSWORD` | Redis 密码 |
| `ELASTIC_PASSWORD` | Elasticsearch 密码 |
| `KIBANA_SYSTEM_PASSWORD` | Kibana 连接 Elasticsearch 的服务账户密码 |
| `RABBITMQ_PASSWORD` | RabbitMQ 密码 |
| `RABBITMQ_NODE_HOSTNAME` | RabbitMQ 节点主机名，默认 `rabbitmq` |
| `SEAWEED_ADMIN_PASSWORD` | SeaweedFS 网页管理密码 |
| `S3_ACCESS_KEY` | 对象存储访问密钥 |
| `S3_SECRET_KEY` | 对象存储私钥 |
| `AI_API_KEY` | AI 模型 API Key，Docker 完整部署必填 |
| `AI_BASE_URL` | OpenAI 兼容模型接口地址 |
| `AI_RERANK_URL` | 重排序接口地址 |

## 处理限制

- 单份源文件最大 50 MiB；合并或图片转 PDF 每次最多 20 份、合计 50 MiB
- 普通 PDF 工具最多处理 300 页
- 单页渲染或导入的图片最多 1600 万像素；照片转 PDF 保持比例，页面不大于同方向的 A4 边界
- 批注、合并、拆分和整理仅接受未加密、未签名的 PDF；合并、拆分和整理暂不支持含交互表单的 PDF
- Word 输入支持无宏 DOCX，嵌入图片会排版，含外部数据链接的文档需先嵌入源数据；PDF 转 DOCX 不重建图片、表格或原版式
- AI 阅读最多处理 200 页
- 扫描件不执行 OCR
