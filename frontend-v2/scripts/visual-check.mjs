/**
 * PRESS 界面自查：截图 + 横向溢出检查 + 结果面板渲染（接口用样例数据模拟）。
 *
 *   node scripts/visual-check.mjs [shots|overflow|results|all]
 *
 * 需要开发服务器已在 http://127.0.0.1:5174 运行。
 */
import { chromium } from "@playwright/test";
import { mkdirSync } from "node:fs";

const mode = process.argv[2] ?? "all";
const out = ".screenshots";
const base = "http://127.0.0.1:5174";
const sample = "../backend/target/verification/api-sample.pdf";
mkdirSync(out, { recursive: true });

const INFO = {
  pageCount: 3,
  standardMetadata: {
    Title: "季度审阅记录 / Quarterly Review",
    Author: "文档工作台",
    Subject: "样例文档",
    Keywords: "pdf, workbench, sample",
    Creator: "LibreOffice 7.6",
    Producer: "PDFBox 3.0",
    CreationDate: "2026-11-18T09:12:00Z",
    ModificationDate: "2026-11-19T10:04:00Z",
  },
  customMetadata: { Department: "Archive", Revision: "3" },
  xmp: null,
  bookmarks: [
    { title: "一、封面与说明", page: 1, externalUri: null, children: [] },
    {
      title: "二、数据表",
      page: 2,
      externalUri: null,
      children: [{ title: "2.1 Alpha 行", page: 2, externalUri: null, children: [] }],
    },
  ],
  annotations: [
    {
      page: 1,
      type: "Highlight",
      contents: "请核对审阅人邮箱",
      author: "reviewer",
      bounds: { x: 90, y: 700, width: 180, height: 14 },
    },
  ],
  diagnostics: ["未发现字体嵌入缺失"],
};

const TEXT = {
  pages: [
    {
      page: 1,
      text: "Alpha audit@example.invalid 2026-11-18\n\nName\tValue\nAlpha\t42",
      spans: [],
      blocks: [
        {
          page: 1,
          start: 0,
          end: 40,
          text: "Alpha audit@example.invalid 2026-11-18",
          font: "Helvetica",
          fontSize: 11,
          bounds: { x: 72, y: 720, width: 220, height: 14 },
          fillColor: null,
        },
      ],
      paragraphs: [],
      diagnostics: [],
    },
  ],
};

const browser = await chromium.launch();
const problems = [];

async function session(viewport) {
  const context = await browser.newContext({
    viewport,
    deviceScaleFactor: 1,
    locale: "zh-CN",
  });
  const page = await context.newPage();
  page.on("pageerror", (error) => problems.push(`[pageerror] ${error.message}`));
  page.on("console", (message) => {
    const text = message.text();
    if (message.type() === "error" && !text.includes("500")) {
      problems.push(`[console] ${text}`);
    }
  });
  return { context, page };
}

async function mock(page) {
  await page.route("**/api/v1/account/session", (route) =>
    route.fulfill({
      json: {
        authenticated: false,
        workspaceId: "8f1c2f2e-1a44-4f7c-9a0b-3d4e5f6a7b8c",
        user: null,
      },
    }),
  );
  await page.route("**/ai/status", (route) =>
    route.fulfill({ json: { configured: true } }),
  );
  await page.route("**/api/v1/pdf/info", (route) => route.fulfill({ json: INFO }));
  await page.route("**/api/v1/pdf/text", (route) => route.fulfill({ json: TEXT }));
  await page.route("**/api/v1/pdf/images", (route) =>
    route.fulfill({
      status: 200,
      headers: {
        "content-type": "application/zip",
        "content-disposition": 'attachment; filename="images.zip"',
        "X-Images-Total": "7",
        "X-Images-Exported": "6",
      },
      body: "PK\u0003\u0004",
    }),
  );
  await page.route("**/api/v1/account/csrf", (route) =>
    route.fulfill({ json: { headerName: "X-CSRF-Token", token: "test-token" } }),
  );
  await page.route("**/api/v1/pdf/ai/documents", (route) =>
    route.fulfill({
      json: { id: "doc-1", name: "api-sample.pdf", pages: 1, encrypted: false, status: "READY" },
    }),
  );
  await page.route("**/api/v1/pdf/ai/conversations", (route) =>
    route.fulfill({
      json: { id: "c1", documentId: "doc-1", title: "新会话", updatedAt: Date.now() },
    }),
  );
  const ANSWER = {
    id: "m2",
    conversationId: "c1",
    role: "assistant",
    text: "这份文档是一份季度审阅记录。\n\n## 要点\n- 审阅人邮箱为 audit@example.invalid\n- 表格中 Alpha 行的数值为 42\n\n第 1 页给出了审阅人与日期。",
    status: "COMPLETED",
    error: "",
    mode: "ASK",
    question: "",
    citations: [
      {
        id: "p1-1",
        documentId: "doc-1",
        page: 1,
        quote: "Alpha audit@example.invalid 2026-11-18",
        bounds: [{ x: 72, y: 700, width: 220, height: 16 }],
      },
    ],
    sequence: 2,
  };
  await page.route("**/api/v1/pdf/ai/conversations/c1/messages", (route) => {
    if (route.request().method() === "GET")
      return route.fulfill({
        json: [
          {
            ...ANSWER,
            id: "m1",
            role: "user",
            text: "用三句话概括这份文档",
            question: "用三句话概括这份文档",
            status: "COMPLETED",
            citations: [],
            sequence: 1,
          },
          ANSWER,
        ],
      });
    return route.fulfill({ json: { ...ANSWER, status: "RUNNING", text: "" } });
  });
  await page.route("**/api/v1/pdf/ai/runs/m2/events", (route) =>
    route.fulfill({
      status: 200,
      headers: { "content-type": "text/event-stream" },
      body: `event: snapshot\ndata: ${JSON.stringify({ message: ANSWER, stage: "整理引用…" })}\n\n`,
    }),
  );
}

async function shot(name, viewport, prepare) {
  const { context, page } = await session(viewport);
  await mock(page);
  await page.goto(base, { waitUntil: "networkidle" });
  await page.waitForTimeout(500);
  if (prepare) await prepare(page);
  await page.screenshot({ path: `${out}/${name}.png` });
  await context.close();
}

if (mode === "all" || mode === "shots") {
  await shot("desktop-1440", { width: 1440, height: 900 });
  await shot("loaded-1440", { width: 1440, height: 900 }, async (page) => {
    await page.getByLabel("选择 PDF 文件").first().setInputFiles(sample);
    await page.waitForTimeout(1400);
  });
  await shot("cmd", { width: 1440, height: 900 }, async (page) => {
    await page.keyboard.press("Control+k");
    await page.waitForTimeout(350);
  });
  await shot("account", { width: 1440, height: 900 }, async (page) => {
    await page.getByRole("button", { name: "登录" }).click();
    await page.waitForTimeout(350);
  });
  await shot("note", { width: 1440, height: 900 }, async (page) => {
    await page.getByRole("button", { name: "打开 AI 便签" }).click();
    await page.waitForTimeout(400);
  });
  await shot("multi-1440", { width: 1440, height: 900 }, async (page) => {
    await page
      .getByLabel("选择 PDF 文件")
      .first()
      .setInputFiles("../backend/target/verification/continuous.pdf");
    await page.waitForTimeout(1600);
  });
  await shot("tablet-1024", { width: 1024, height: 800 });
  await shot("mobile-390", { width: 390, height: 844 });
}

if (mode === "all" || mode === "flows") {
  const { context, page } = await session({ width: 1440, height: 940 });
  await mock(page);
  await page.goto(base, { waitUntil: "networkidle" });
  await page.getByLabel("选择 PDF 文件").first().setInputFiles(sample);
  await page.waitForTimeout(800);
  await page.getByRole("button", { name: /图片提取/ }).first().click();
  await page.waitForTimeout(250);
  await page.getByRole("button", { name: "提取图片" }).click();
  await page.waitForTimeout(800);
  await page.screenshot({ path: `${out}/flow-delivery.png` });

  await page.getByRole("button", { name: "打开 AI 便签" }).click();
  await page.waitForTimeout(300);
  await page.getByRole("button", { name: "用三句话概括这份文档" }).click();
  await page.waitForTimeout(900);
  await page.screenshot({ path: `${out}/flow-note.png` });
  await context.close();
}

if (mode === "all" || mode === "results") {
  const { context, page } = await session({ width: 1440, height: 940 });
  await mock(page);
  await page.goto(base, { waitUntil: "networkidle" });
  await page.getByLabel("选择 PDF 文件").first().setInputFiles(sample);
  await page.waitForTimeout(900);
  await page.getByRole("button", { name: /07.*文档信息|文档信息/ }).first().click();
  await page.waitForTimeout(250);
  await page.getByRole("button", { name: "读取信息" }).click();
  await page.waitForTimeout(700);
  await page.screenshot({ path: `${out}/results-info.png` });
  await page.getByRole("button", { name: "书签" }).click();
  await page.waitForTimeout(250);
  await page.screenshot({ path: `${out}/results-bookmarks.png` });

  await page.getByRole("button", { name: /01.*文本提取|文本提取/ }).first().click();
  await page.waitForTimeout(250);
  await page.getByRole("button", { name: "提取文本" }).click();
  await page.waitForTimeout(700);
  await page.getByRole("button", { name: "文本块" }).click();
  await page.waitForTimeout(200);
  const blocks = page.locator(".record");
  if (await blocks.count()) {
    await blocks.first().click();
    await page.waitForTimeout(500);
  }
  await page.screenshot({ path: `${out}/results-text.png` });
  await context.close();
}

if (mode === "all" || mode === "overflow") {
  for (const width of [320, 390, 768, 980, 1024, 1280, 1440, 1920]) {
    const { context, page } = await session({ width, height: 980 });
    await mock(page);
    await page.goto(base, { waitUntil: "networkidle" });
    await page.waitForTimeout(250);
    const data = await page.evaluate(() => ({
      page: document.documentElement.scrollWidth,
      offenders: [...document.querySelectorAll("body *")]
        .filter((el) => el.checkVisibility())
        .filter((el) => el.getBoundingClientRect().right > innerWidth + 1)
        .map((el) => `${el.tagName}.${String(el.className).slice(0, 40)}`)
        .slice(0, 6),
    }));
    if (data.page > width)
      problems.push(
        `[overflow] ${width}px: ${data.page} ${data.offenders.join(" | ")}`,
      );
    await context.close();
  }
}

await browser.close();
console.log(problems.length ? problems.join("\n") : "press visual check clean");