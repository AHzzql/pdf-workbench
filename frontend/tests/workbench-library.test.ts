import { flushPromises, mount } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import { afterEach, expect, it, vi } from "vitest";
import WorkbenchView from "../src/views/WorkbenchView.vue";

vi.mock("../src/components/PdfPreview.vue", () => ({
  default: { name: "PdfPreview", props: ["file"], template: "<div />" },
}));

afterEach(() => vi.unstubAllGlobals());

it("跨工具保留已打开的 PDF，改变预览不改变合并顺序", async () => {
  vi.stubGlobal("fetch", async (url: string, options: RequestInit) => {
    if (url.endsWith("/library")) {
      if (options.method !== "POST") return Response.json([]);
      const file = (options.body as FormData).get("file") as File;
      return Response.json({
        id: file.name,
        name: file.name,
        size: file.size,
        createdAt: 1,
      });
    }
    if (url.endsWith("/csrf"))
      return Response.json({ headerName: "X-CSRF-TOKEN", token: "test" });
    return Response.json({
      authenticated: false,
      user: null,
      workspaceId: "guest",
    });
  });
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:tool", component: WorkbenchView }],
  });
  await router.push("/text");
  const panel = mount(WorkbenchView, { global: { plugins: [router] } });
  try {
    const files = ["封面.pdf", "正文.pdf"].map(
      (name) => new File(["%PDF-"], name),
    );
    const input = panel.get('[aria-label="选择 PDF 文件"]');
    Object.defineProperty(input.element, "files", {
      configurable: true,
      value: files,
    });
    await input.trigger("change");
    expect(panel.findAll(".source-item")).toHaveLength(2);
    await panel.get('.source-item[title="正文.pdf"]').trigger("click");
    expect(panel.getComponent({ name: "PdfPreview" }).props("file")).toBe(
      files[1],
    );
    Object.defineProperty(input.element, "files", {
      configurable: true,
      value: [new File(["invalid"], "错误.txt")],
    });
    await input.trigger("change");
    expect(panel.get(".source-error").text()).toContain("请选择 PDF 文件");
    expect(panel.getComponent({ name: "PdfPreview" }).props("file")).toBe(
      files[1],
    );
    await router.push("/merge");
    await flushPromises();
    expect(panel.findAll(".queue-name").map((name) => name.text())).toEqual([
      "封面.pdf",
      "正文.pdf",
    ]);
    await panel.get('[aria-label="上移第 2 个文件"]').trigger("click");
    await router.push("/text");
    await flushPromises();
    expect(
      panel.findAll(".source-item").map((entry) => entry.attributes("title")),
    ).toEqual(["正文.pdf", "封面.pdf"]);
    expect(panel.getComponent({ name: "PdfPreview" }).props("file")).toBe(
      files[1],
    );
    await panel.get('[aria-label="从文件库关闭第 1 份文件"]').trigger("click");
    expect(panel.getComponent({ name: "PdfPreview" }).props("file")).toBe(
      files[0],
    );
  } finally {
    panel.unmount();
  }
});
