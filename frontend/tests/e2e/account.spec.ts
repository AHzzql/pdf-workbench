import { test, expect } from "@playwright/test";
import path from "node:path";
const fixture = path.resolve("../backend/target/verification/api-sample.pdf");
test("游客开箱可用，账户闭环切换文件库并恢复本账户 PDF", async ({
  page,
  browser,
}) => {
  await page.goto("/");
  const login = page.getByRole("button", { name: "登录", exact: true });
  const saved = page.getByRole("button", {
    name: "打开已保存 PDF：api-sample.pdf",
  });
  await expect(login).toBeVisible();
  await expect(login.locator("span")).toBeVisible();
  expect((await login.boundingBox())!.y).toBeLessThan(48);
  await expect(page.locator(".account-dialog")).not.toBeVisible();
  await page.getByLabel("选择 PDF 文件").setInputFiles(fixture);
  await page.getByRole("button", { name: "提取文本", exact: true }).click();
  await expect(page.locator(".extracted-text")).toContainText("Alpha");
  await expect(
    page.locator('.source-item[title="api-sample.pdf"]'),
  ).toContainText("已保存");
  await page.reload();
  await saved.click();
  await page.getByRole("button", { name: "提取文本", exact: true }).click();
  await expect(page.locator(".extracted-text")).toContainText("Alpha");
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.locator(".account-dialog")).toBeVisible();
  await page.screenshot({
    path: "test-results/account-login.png",
    fullPage: true,
  });
  await page.getByRole("button", { name: "创建账户", exact: true }).click();
  const email = `browser-${crypto.randomUUID()}@example.com`;
  await page.locator("dialog [name=displayName]").fill("账户甲");
  await page.locator("dialog [name=email]").fill(email);
  await page.locator("dialog [name=password]").fill("example-password-2026");
  await page
    .locator("dialog [name=confirmPassword]")
    .fill("example-password-2026");
  await page.getByRole("button", { name: "创建账户", exact: true }).click();
  await expect(page.locator("dialog [role=status]")).toContainText(
    "账户已创建",
  );
  await page.locator("dialog [name=password]").fill("example-password-2026");
  await page.locator("dialog .account-primary").click();
  await expect(page.locator(".account-dialog")).not.toBeVisible();
  await expect(page.locator(".account-entry")).toContainText("账户甲");
  await expect(page.locator(".extracted-text")).toHaveCount(0);
  await expect(
    page.locator('.source-item[title="api-sample.pdf"]'),
  ).toHaveCount(0);
  await page.getByLabel("选择 PDF 文件").setInputFiles(fixture);
  await expect(
    page.locator('.source-item[title="api-sample.pdf"]'),
  ).toContainText("已保存");
  await page.getByRole("button", { name: "账户设置" }).click();
  await page.locator("dialog [name=displayName]").fill("独立昵称");
  await page.locator("dialog .account-primary").click();
  await expect(page.locator(".account-entry")).toContainText("独立昵称");
  await page.screenshot({
    path: "test-results/account-profile.png",
    fullPage: true,
  });
  await page.getByRole("button", { name: "关闭账户面板" }).click();
  await page.reload();
  await expect(page.locator(".account-entry")).toContainText("独立昵称");
  await saved.click();
  await page.getByRole("button", { name: "提取文本", exact: true }).click();
  await expect(page.locator(".extracted-text")).toContainText("Alpha");
  await page.getByRole("button", { name: "账户设置" }).click();
  await page.getByRole("button", { name: "账户安全", exact: true }).click();
  await page
    .locator("dialog [name=currentPassword]")
    .fill("example-password-2026");
  await page
    .locator("dialog [name=password]")
    .fill("changed-example-password-2026");
  await page
    .locator("dialog [name=confirmPassword]")
    .fill("changed-example-password-2026");
  await page.locator("dialog .account-primary").click();
  await expect(page.locator("dialog [role=status]")).toContainText(
    "密码已更新",
  );
  await expect(page.locator(".account-entry")).toContainText("登录");
  await expect(page.locator(".extracted-text")).toHaveCount(0);
  await expect(saved).toHaveCount(0);
  await page.locator("dialog [name=email]").fill(email);
  await page
    .locator("dialog [name=password]")
    .fill("changed-example-password-2026");
  await page.locator("dialog .account-primary").click();
  await expect(page.locator(".account-entry")).toContainText("独立昵称");
  await expect(saved).toBeVisible();
  const other = await browser.newContext();
  try {
    const otherPage = await other.newPage();
    await otherPage.goto(new URL("/", page.url()).href);
    await otherPage.getByRole("button", { name: "登录", exact: true }).click();
    await otherPage.locator("dialog [name=email]").fill(email);
    await otherPage
      .locator("dialog [name=password]")
      .fill("changed-example-password-2026");
    await otherPage.locator("dialog .account-primary").click();
    await expect(
      otherPage.getByRole("button", { name: "打开已保存 PDF：api-sample.pdf" }),
    ).toBeVisible();
  } finally {
    await other.close();
  }
  await page.getByRole("button", { name: "账户设置" }).click();
  await page.getByRole("button", { name: "退出登录", exact: true }).click();
  await expect(page.locator(".account-dialog")).not.toBeVisible();
  await expect(page.locator(".extracted-text")).toHaveCount(0);
  await expect(saved).toHaveCount(0);
});
test("账户服务故障不阻断游客，入口和弹窗适配各宽度", async ({ page }) => {
  await page.route("**/api/v1/account/session", (route) =>
    route.fulfill({
      status: 503,
      contentType: "application/json",
      body: JSON.stringify({ message: "账户连接暂不可用" }),
    }),
  );
  await page.goto("/");
  await page.getByLabel("选择 PDF 文件").setInputFiles(fixture);
  await page.getByRole("button", { name: "提取文本", exact: true }).click();
  await expect(page.locator(".extracted-text")).toContainText("Alpha");
  for (const width of [320, 390, 768, 960, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    await expect(
      page.getByRole("button", { name: "登录", exact: true }).locator("span"),
    ).toBeVisible();
    await page.getByRole("button", { name: "登录", exact: true }).click();
    await expect(page.locator(".account-dialog")).toBeVisible();
    const layout = await page.evaluate(() => ({
      width: innerWidth,
      offset: scrollX,
      containers: [
        ...document.querySelectorAll(
          "html,body,.studio,.studio-rail,.file-library,.workspace,.studio-tools,.preview-scroll",
        ),
      ].map((el) => ({
        tag: el.tagName,
        class: el.className,
        scroll: el.scrollWidth,
        rect: el.getBoundingClientRect().toJSON(),
      })),
      page: document.documentElement.scrollWidth,
      overflow: [...document.querySelectorAll("body *")]
        .filter((el) => el.checkVisibility())
        .filter((el) => {
          const r = el.getBoundingClientRect();
          return r.right > innerWidth + 1 && r.width < innerWidth * 2;
        })
        .map((el) => ({
          tag: el.tagName,
          class: el.className,
          width: el.getBoundingClientRect().width,
          right: el.getBoundingClientRect().right,
        }))
        .slice(0, 20),
    }));
    expect(layout.page, JSON.stringify(layout)).toBeLessThanOrEqual(width);
    for (const key of ["Tab", "Tab", "Shift+Tab"]) {
      await page.keyboard.press(key);
      expect(
        await page
          .locator(".account-dialog")
          .evaluate((el) => el.contains(document.activeElement)),
      ).toBe(true);
    }
    await page.screenshot({
      path: `test-results/account-dialog-${width}.png`,
      fullPage: true,
    });
    await page.keyboard.press("Escape");
    await expect(page.locator(".account-dialog")).not.toBeVisible();
    await expect(
      page.getByRole("button", { name: "登录", exact: true }),
    ).toBeFocused();
  }
});

test("游客浏览器会话独立，过期空间不能恢复旧历史", async ({
  page,
  browser,
}) => {
  const firstSession = page.waitForResponse((response) =>
    response.url().endsWith("/api/v1/account/session"),
  );
  await page.goto("/");
  const session = await (await firstSession).json();
  expect(session.authenticated).toBe(false);
  expect(session.workspaceId).toMatch(/^[a-f0-9-]{36}$/);
  const isolated = await browser.newContext();
  try {
    const otherPage = await isolated.newPage();
    const otherSessionResponse = otherPage.waitForResponse((response) =>
      response.url().endsWith("/api/v1/account/session"),
    );
    await otherPage.goto(new URL("/", page.url()).href);
    const otherSession = await (await otherSessionResponse).json();
    expect(otherSession.workspaceId).not.toBe(session.workspaceId);
    const stale = await isolated.request.get(
      new URL("/api/v1/pdf/ai/status", page.url()).href,
      { headers: { "X-Chat-Space": session.workspaceId } },
    );
    expect(stale.status()).toBe(409);
    const withoutCsrf = await page.request.post(
      "/api/v1/pdf/ai/conversations/search",
      { data: { query: "" } },
    );
    expect(withoutCsrf.status()).toBe(403);
    const historyRequest = page.waitForRequest((request) =>
      request.url().endsWith("/conversations/search"),
    );
    const historyResponse = page.waitForResponse((response) =>
      response.url().endsWith("/conversations/search"),
    );
    await page.getByRole("button", { name: "打开 PDF 智能助手" }).click();
    const history = await historyRequest;
    expect((await historyResponse).status()).toBe(200);
    expect(history.headers()["x-chat-space"]).toBe(session.workspaceId);
    expect(history.headers()["x-csrf-token"]).toBeTruthy();
    await page.evaluate((workspace) => {
      localStorage.setItem(
        `pdf-ai-conversation:${workspace}`,
        "old-private-conversation",
      );
      localStorage.setItem("pdf-ai-conversation", "legacy-shared-conversation");
    }, session.workspaceId);
    const requested: string[] = [];
    page.on("request", (request) => requested.push(request.url()));
    await page.context().clearCookies();
    const freshSession = page.waitForResponse((response) =>
      response.url().endsWith("/api/v1/account/session"),
    );
    await page.reload();
    const fresh = await (await freshSession).json();
    expect(fresh.workspaceId).not.toBe(session.workspaceId);
    const freshHistory = page.waitForResponse((response) =>
      response.url().endsWith("/conversations/search"),
    );
    await page.getByRole("button", { name: "打开 PDF 智能助手" }).click();
    expect((await freshHistory).status()).toBe(200);
    await expect(page.locator(".ai-window")).toBeVisible();
    expect(
      requested.some((url) =>
        /old-private-conversation|legacy-shared-conversation/.test(url),
      ),
    ).toBe(false);
    await page.getByRole("button", { name: "关闭助手", exact: true }).click();
    await page.getByLabel("选择 PDF 文件").setInputFiles(fixture);
    await page.getByRole("button", { name: "提取文本", exact: true }).click();
    await expect(page.locator(".extracted-text")).toContainText("Alpha");
  } finally {
    await isolated.close();
  }
});
