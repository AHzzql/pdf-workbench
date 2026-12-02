import { expect, test } from "@playwright/test";

const sample = "../backend/target/verification/api-sample.pdf";

const TEXT = {
  pages: [
    {
      page: 1,
      text: "Alpha audit@example.invalid 2026-11-18",
      spans: [],
      blocks: [
        {
          page: 1,
          start: 0,
          end: 38,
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

test.beforeEach(async ({ page }) => {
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
  await page.route("**/api/v1/pdf/text", (route) => route.fulfill({ json: TEXT }));
  await page.goto("/");
});

test("上纸后渲染页面并在作业之间切换", async ({ page }) => {
  await expect(page.getByRole("heading", { name: "把 PDF 放到台面上" })).toBeVisible();
  await page.getByLabel("选择 PDF 文件").first().setInputFiles(sample);
  await expect(page.getByText("api-sample.pdf").first()).toBeVisible();
  await expect(page.getByRole("button", { name: "下一页" })).toBeDisabled();
  await page.getByRole("button", { name: /表格提取/ }).click();
  await expect(page.getByRole("heading", { name: "表格提取" })).toBeVisible();
  await expect(page.getByRole("button", { name: "解析表格" })).toBeVisible();
});

test("运行文本作业后产出校样并可定位文本块", async ({ page }) => {
  await page.getByLabel("选择 PDF 文件").first().setInputFiles(sample);
  await page.getByRole("button", { name: /文本提取/ }).click();
  await page.getByRole("button", { name: "提取文本" }).click();
  await expect(page.getByText("第 1 页 · 1 块")).toBeVisible();
  await page.getByRole("button", { name: "文本块" }).click();
  await page.locator(".record").first().click();
  await expect(page.locator(".hit")).toHaveCount(1);
});

test("命令台可筛选作业并切换", async ({ page }) => {
  await page.keyboard.press("Control+k");
  const input = page.getByLabel("搜索作业或操作");
  await expect(input).toBeVisible();
  await input.fill("水印");
  await expect(page.getByRole("option", { name: /文档水印/ })).toBeVisible();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("heading", { name: "文档水印" })).toBeVisible();
});

test("窄屏不出现横向溢出", async ({ page }) => {
  for (const width of [320, 390, 768, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    const scrollWidth = await page.evaluate(
      () => document.documentElement.scrollWidth,
    );
    expect(scrollWidth, `${width}px`).toBeLessThanOrEqual(width);
  }
});