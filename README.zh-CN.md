# Paperwork

**自己部署的 PDF / Word 工作台，提供独立 Windows 客户端。** 阅读、搜索、整理页面和转换格式，都能在同一个工作区完成。

[English](README.md) · [Windows 下载](https://github.com/AHzzql/pdf-workbench/releases) · [快速开始](#快速开始) · [反馈问题](https://github.com/AHzzql/pdf-workbench/issues/new)

![Paperwork 桌面工作台：文件库、样例 PDF 预览和文本提取](docs/assets/paperwork-workbench.png)

## 常用操作

- **阅读与检索**：预览 PDF、定位关键词或正则匹配、提取文本和表格、添加文字便签。
- **整理页面**：拖动缩略图排序，旋转、复制或移除页面，合并或拆分 PDF。
- **转换与导出**：DOCX 转 PDF、PDF 文本转可编辑 DOCX、页面转图片，以及提取嵌入图片。
- **交付文件**：添加水印、设置保护、签署与验签。
- **工作空间**：默认游客使用。登录后可使用账户专属的文件库和 AI 对话；AI 可选。

扫描件不执行 OCR。PDF 转 DOCX 提取已有文本，不重建原版式。

## 快速开始

### 1. 启动服务

安装 Docker 和 **Docker Compose 2.24.4 或更高版本**。在新检出的目录中：

```bash
git clone --branch feature/stirling-pdf-tools https://github.com/AHzzql/pdf-workbench.git
cd pdf-workbench
cp .env.stirling.example .env.stirling.local
```

替换 `.env.stirling.local` 中的服务凭据占位值。暂不需要 AI 时，将 `STIRLING_AI_API_KEY` 留空。

```bash
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml build gateway web
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml up -d --no-build --wait gateway worker
```

打开[工作台](http://127.0.0.1:5182/)或 [API 文档](http://127.0.0.1:5182/swagger-ui/index.html)。服务默认仅监听本机。

本机使用 IntelliJ IDEA 或 Navicat 时，请按[本地开发部署说明](docs/architecture.md#compose-configuration)追加 `compose.demo.yml` 和 `--profile admin`。已启用本机端口的部署在重建时也需保留这两项。开发配置和 Docker 共用 `.env.stirling.local`，每行使用不带引号的 `KEY=value`。

### 2. 打开 Windows 桌面端

从 [Releases](https://github.com/AHzzql/pdf-workbench/releases) 获取 **Windows x64 安装包**，或完整解压便携包后双击 `Paperwork.exe`。应用内置渲染运行时和工作台，不调用系统浏览器。PDF 处理、账户和 AI 仍使用本机 `127.0.0.1:5182` 的新版服务。

## 开发与贡献

- [架构与部署说明](docs/architecture.md) · [桌面端构建](desktop/README.md)
- [贡献指南](CONTRIBUTING.md) · [版本记录](CHANGELOG.md) · [安全反馈](SECURITY.md)

项目自有代码采用 [Apache-2.0](LICENSE)。依赖、字体和运行时见[第三方许可说明](THIRD_PARTY_NOTICES.md)。

如果 Paperwork 能帮你处理日常文件，欢迎点个 **Star**，方便下次找到它。也欢迎分享具体的使用场景或可复现的问题。
