# Paperwork

**A self-hosted PDF and Word workbench for Windows and the web.** Search a document, rearrange its pages, and convert it without leaving the workspace. Use the standalone Windows client or open the same workbench in your browser.

[中文文档](README.zh-CN.md) · [Windows downloads](https://github.com/AHzzql/pdf-workbench/releases) · [Quick start](#quick-start) · [Report a bug](https://github.com/AHzzql/pdf-workbench/issues/new)

![Paperwork desktop workbench showing a sample PDF, file library, and extraction panel](docs/assets/paperwork-workbench.png)

## What you can do

- **Read and search:** preview PDFs, jump to text matches, extract text or tables, and add text notes.
- **Organize pages:** drag thumbnails to reorder, rotate, duplicate or remove pages; merge or split PDFs.
- **Convert and export:** convert DOCX to PDF, export text-based PDFs to editable DOCX, and work with page images or embedded images.
- **Prepare documents for sharing:** add watermarks, configure PDF protection, and sign or verify documents.
- **Keep a workspace:** start as a guest. Sign in to use an account-scoped file library and AI chats. AI is optional.

The current interface is in Simplified Chinese. Scans are not OCR-processed, and PDF-to-DOCX extracts text rather than reconstructing the original layout.

## Quick start

### 1. Run the service

Use Docker with Compose **2.24.4 or newer**. In a fresh checkout of the Paperwork branch:

```bash
git clone --branch feature/stirling-pdf-tools https://github.com/AHzzql/pdf-workbench.git
cd pdf-workbench
cp .env.stirling.example .env.stirling.local
```

Replace the service credential placeholders in `.env.stirling.local`. Leave `STIRLING_AI_API_KEY` empty unless you want to enable AI with a model provider you configure.

```bash
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml build gateway web
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml up -d --no-build --wait gateway worker
```

Open [the workbench](http://127.0.0.1:5182/) or [the API reference](http://127.0.0.1:5182/swagger-ui/index.html). The gateway listens on loopback by default.

For IntelliJ IDEA or Navicat, follow the [local development setup](docs/architecture.md#compose-configuration). Include `compose.demo.yml` and `--profile admin` when recreating a stack with local service ports. Java and Compose share unquoted `KEY=value` lines in `.env.stirling.local`.

### 2. Open Paperwork for Windows

Get the **Windows x64 installer** from [Releases](https://github.com/AHzzql/pdf-workbench/releases), or fully extract the portable ZIP and double-click `Paperwork.exe`. The app ships its own renderer and workbench: it does not launch a system browser. Keep the service running at `127.0.0.1:5182` for PDF processing, accounts, and AI. See the [desktop build guide](desktop/README.md) to build it from source.

## Develop

[Architecture and deployment](docs/architecture.md) · [Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md)

- **Backend:** Java 25 and Maven. Apache PDFBox handles PDF operations; Stirling Office Convert rebuilds editable DOCX text and tables and retains images. LibreOffice Writer handles Word-to-PDF in the full Docker image.
- **Workbench:** Vue, TypeScript, and PDF.js. Docker and Windows packages build this frontend.
- **Desktop:** Electron with packaged workbench assets, using the same application APIs as the web frontend.

Paperwork's own code is [Apache-2.0](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for fonts, libraries, and runtimes.

If Paperwork fits your workflow, **give the repository a Star** to find it again and follow future releases. Reproducible bug reports and examples of real workflows are welcome.
