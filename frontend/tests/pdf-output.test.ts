import { afterEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import WorkbenchView from "../src/views/WorkbenchView.vue";
import { useAccount } from "../src/composables/useAccount";

vi.mock("../src/components/PdfPreview.vue", () => ({
  default: {
    name: "PdfPreview",
    props: ["file", "password", "selection"],
    template: "<div />",
  },
}));

const bounds = { x: 60, y: 700, width: 72, height: 12 };
let wrapper: VueWrapper | undefined;

afterEach(() => {
  wrapper?.unmount();
  useAccount().user.value = null;
  wrapper = undefined;
  vi.unstubAllGlobals();
});

async function start(tool: string, ...replies: Response[]) {
  const requests: { url: string; body: FormData }[] = [];
  const create = vi.fn<(blob: Blob) => string>(() => "blob:output");
  const revoke = vi.fn();
  vi.stubGlobal(
    "URL",
    class extends URL {
      static createObjectURL = create;
      static revokeObjectURL = revoke;
    },
  );
  vi.stubGlobal("fetch", async (url: string, options: RequestInit) => {
    if (url === "/api/v1/account/session")
      return Response.json({
        authenticated: false,
        user: null,
        workspaceId: "guest",
      });
    if (url === "/api/v1/account/csrf")
      return Response.json({ headerName: "X-CSRF-TOKEN", token: "test" });
    if (url === "/api/v1/pdf/ai/library") {
      if (options.method !== "POST") return Response.json([]);
      const file = (options.body as FormData).get("file") as File;
      return Response.json({
        id: file.name,
        name: file.name,
        size: file.size,
        createdAt: 1,
      });
    }
    requests.push({ url, body: options.body as FormData });
    const reply = replies.shift();
    if (!reply) throw new Error("Unexpected request: " + url);
    return reply;
  });
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/:tool", component: WorkbenchView }],
  });
  await router.push("/" + tool);
  wrapper = mount(WorkbenchView, { global: { plugins: [router] } });
  const select = async (name: string) => {
    const input = wrapper!.get('[aria-label="选择 PDF 文件"]');
    Object.defineProperty(input.element, "files", {
      configurable: true,
      value: [new File(["pdf"], name)],
    });
    await input.trigger("change");
  };
  await select("验收材料.PDF");
  await flushPromises();
  return { w: wrapper, requests, select, create, revoke, router };
}

describe("工作台状态隔离", () => {
  const range = 'input[placeholder="全部页，例如 1,3-5"]';
  const order = 'input[placeholder="例如 3,1-2"]';
  it("同一文件各工具保留自己的页码，换文件时全部重置", async () => {
    const { w, router, select } = await start("pdf-to-images");
    await w.get(range).setValue("2");
    await router.push("/organize");
    expect(w.get<HTMLInputElement>(order).element.value).toBe("");
    await w.get(order).setValue("3,1");
    await router.push("/pdf-to-word");
    expect(w.get<HTMLInputElement>(range).element.value).toBe("");
    await w.get(range).setValue("4");
    await router.push("/pdf-to-images");
    expect(w.get<HTMLInputElement>(range).element.value).toBe("2");
    await router.push("/organize");
    expect(w.get<HTMLInputElement>(order).element.value).toBe("3,1");
    await select("新.pdf");
    for (const tool of ["pdf-to-images", "pdf-to-word"]) {
      await router.push("/" + tool);
      expect(w.get<HTMLInputElement>(range).element.value).toBe("");
    }
  });
  it("新文档提取全部页，文本、表格、水印互不继承范围", async () => {
    const { w, router, select, requests } = await start(
      "text",
      Response.json({ pages: [] }),
    );
    await w.get(range).setValue("3");
    await select("一页.pdf");
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(requests[0].body.get("pages")).toBe("");
    await w.get(range).setValue("2");
    for (const tool of ["tables", "watermark"]) {
      await router.push("/" + tool);
      expect(w.get<HTMLInputElement>(range).element.value).toBe("");
      await w.get(range).setValue("5");
    }
  });
  it("切换文件和离开移除模式后都必须再次确认", async () => {
    const { w, select, requests } = await start("signatures");
    const choose = (index: number) =>
      w.findAll(".segmented button")[index].trigger("click");
    const check = () =>
      w.get<HTMLInputElement>('.parameters input[type="checkbox"]');
    await choose(2);
    await check().setValue(true);
    await select("另一份.pdf");
    expect(check().element.checked).toBe(false);
    await check().setValue(true);
    await choose(0);
    await choose(2);
    expect(check().element.checked).toBe(false);
    await w.get(".parameters").trigger("submit");
    expect(requests).toHaveLength(0);
  });
  it("签名请求仅提交当前模式使用的字段", async () => {
    const { w, requests } = await start(
      "signatures",
      ...Array.from({ length: 3 }, () => Response.json([])),
    );
    const submit = async () => {
      await w.get(".parameters").trigger("submit");
      await flushPromises();
      return Array.from(requests.at(-1)!.body.keys()).sort();
    };
    const modes = w.findAll(".segmented button");
    await modes[1].trigger("click");
    const picker = w.get(".file-picker input");
    Object.defineProperty(picker.element, "files", {
      value: [new File(["test"], "test.p12")],
    });
    await picker.trigger("change");
    await w.get('[aria-label="证书密码"]').setValue("test");
    expect(await submit()).toEqual([
      "certificate",
      "certificatePassword",
      "file",
    ]);
    await modes[0].trigger("click");
    expect(await submit()).toEqual(["file"]);
    await modes[2].trigger("click");
    await w.get('.parameters input[type="checkbox"]').setValue(true);
    expect(await submit()).toEqual(["confirmRemoval", "file"]);
  });
  it("进入账户、切换账户和退出时清空草稿、附件和工作文件", async () => {
    const { w, select } = await start("watermark");
    for (const id of ["first", "second", ""]) {
      await w.get('[placeholder="输入水印文字"]').setValue("上一空间的草稿");
      await w.get(".parameters select").setValue("IMAGE");
      const picker = w.get(".file-picker input");
      Object.defineProperty(picker.element, "files", {
        value: [new File(["img"], "old.png")],
      });
      await picker.trigger("change");
      expect(w.text()).toContain("old.png");
      useAccount().user.value = id
        ? { id, email: id + "@example.test", displayName: id }
        : null;
      await flushPromises();
      expect(w.findAll(".source-row")).toHaveLength(0);
      await select("新文件.pdf");
      expect(
        w.get<HTMLInputElement>('[placeholder="输入水印文字"]').element.value,
      ).toBe("");
      await w.get(".parameters select").setValue("IMAGE");
      expect(w.text()).not.toContain("old.png");
      await w.get(".parameters select").setValue("TEXT");
    }
  });
});

function readText(blob: Blob) {
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsText(blob);
  });
}

describe("PDF 检索和结果交付", () => {
  it("按字面搜索含正则符号的关键词，仍可定位并切回正则", async () => {
    const match = {
      page: 2,
      text: "3.14 (A)+",
      start: 0,
      end: 9,
      bounds: [bounds],
    };
    const { w, requests } = await start(
      "text",
      Response.json([match]),
      Response.json([match]),
      Response.json([]),
    );
    await w
      .findAll(".segmented button")
      .find((button) => button.text() === "关键词搜索")!
      .trigger("click");
    await w.get('input[placeholder="输入关键词"]').setValue(match.text);
    await w.get('input[placeholder="全部页，例如 1,3-5"]').setValue("2");
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(requests[0]?.url).toBe("/api/v1/pdf/text/search");
    expect(requests[0]?.body.get("pattern")).toBe(String.raw`3\.14 \(A\)\+`);
    expect(requests[0]?.body.get("flags")).toBe("1");
    expect(requests[0]?.body.get("pages")).toBe("2");
    await w.get(".match-card").trigger("click");
    expect(w.getComponent({ name: "PdfPreview" }).props("selection")).toEqual(
      match,
    );
    await w.get('.parameters input[type="checkbox"]').setValue(true);
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(requests[1]?.body.get("flags")).toBe("0");
    await w
      .findAll(".segmented button")
      .find((button) => button.text() === "正则搜索")!
      .trigger("click");
    await w.get('input[placeholder="输入搜索表达式"]').setValue("Alpha|Beta");
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(requests[2]?.body.get("pattern")).toBe("Alpha|Beta");
    expect(w.text()).toContain("未找到匹配文本");
  });

  it("生成带原页码的 UTF-8 TXT，换文档后释放下载地址", async () => {
    const page = { spans: [], blocks: [], paragraphs: [], diagnostics: [] };
    const { w, select, create, revoke } = await start(
      "text",
      Response.json({
        pages: [
          { ...page, page: 2, text: "验收标题\n第二行" },
          { ...page, page: 5, text: "金额：42" },
        ],
      }),
    );
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    const link = w.get('a[download="验收材料.txt"]');
    expect(link.text()).toBe("下载 TXT");
    expect(link.attributes("href")).toBe("blob:output");
    expect(await readText(create.mock.calls[0]![0])).toBe(
      "第 2 页\n验收标题\n第二行\n\n第 5 页\n金额：42",
    );
    await select("新文档.pdf");
    expect(revoke).toHaveBeenCalledWith("blob:output");
    expect(w.find('a[download="验收材料.txt"]').exists()).toBe(false);
  });

  it("空文本不生成 TXT", async () => {
    const { w, create } = await start(
      "text",
      Response.json({
        pages: [
          {
            page: 1,
            text: "",
            spans: [],
            blocks: [],
            paragraphs: [],
            diagnostics: [],
          },
        ],
      }),
    );
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(w.text()).toContain("本页无可提取文本");
    expect(w.find('a[download="验收材料.txt"]').exists()).toBe(false);
    expect(create).not.toHaveBeenCalled();
  });

  it("表格导出使用产生显示结果的页码范围，而不是当前草稿", async () => {
    const table = (page: number) =>
      Response.json([{ page, bounds, rows: [[String(page)]] }]);
    const csv = () =>
      new Response("data", {
        headers: {
          "Content-Type": "text/csv",
          "Content-Disposition": 'attachment; filename="table.csv"',
        },
      });
    const { w, requests } = await start(
      "tables",
      table(2),
      csv(),
      table(5),
      csv(),
    );
    const pages = w.get('input[placeholder="全部页，例如 1,3-5"]');
    await pages.setValue("2");
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(w.get(".page-result h3").text()).toContain("第 2 页");
    await pages.setValue("5");
    await w.get(".page-result button").trigger("click");
    await flushPromises();
    expect(requests[1]?.url).toBe("/api/v1/pdf/tables/csv");
    expect(requests[1]?.body.get("pages")).toBe("2");
    await w.get(".parameters").trigger("submit");
    await flushPromises();
    expect(w.get(".page-result h3").text()).toContain("第 5 页");
    await w.get(".page-result button").trigger("click");
    expect(requests[3]?.body.get("pages")).toBe("5");
    await flushPromises();
  });
});
