import { afterEach, describe, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { defineComponent, shallowRef } from "vue";
import PdfOperationsPanel from "../src/components/PdfOperationsPanel.vue";
import { useDocument } from "../src/composables/useDocument";

let wrapper: VueWrapper | undefined;
afterEach(() => {
  wrapper?.unmount();
  vi.unstubAllGlobals();
});

function start(tool: string, main?: File, response?: Response) {
  const requests: { url: string; body: FormData }[] = [];
  const revoke = vi.fn();
  vi.stubGlobal(
    "URL",
    class extends URL {
      static createObjectURL = () => "blob:operation";
      static revokeObjectURL = revoke;
    },
  );
  vi.stubGlobal("fetch", async (url: string, { body }: RequestInit) => {
    requests.push({ url, body: body as FormData });
    return (
      response ??
      new Response("result", {
        headers: {
          "content-type": "application/pdf",
          "content-disposition": 'attachment; filename="result.pdf"',
        },
      })
    );
  });
  let state!: ReturnType<typeof useDocument>;
  const w = mount(
    defineComponent({
      components: { PdfOperationsPanel },
      setup() {
        state = useDocument();
        if (main) state.select(main);
        return { ...state, tool, sources: shallowRef(main ? [main] : []) };
      },
      template: `<div>
      <PdfOperationsPanel :tool="tool" :file="file" :busy="busy" v-model:password="password"
        v-model:sources="sources" @invalidate="clear" @execute="execute" />
      <a v-if="download" :download="download.name" :href="download.url">下载</a>
      <p class="error">{{error}}</p>
    </div>`,
    }),
  );
  wrapper = w;
  const submit = async () => {
    await w.get("form").trigger("submit");
    await flushPromises();
  };
  const pickFiles = async (...files: File[]) => {
    const input = w.get('input[type="file"]');
    Object.defineProperty(input.element, "files", {
      configurable: true,
      value: files,
    });
    await input.trigger("change");
  };
  return { w, state, submit, pickFiles, requests, revoke };
}
const documentFile = (name: string) =>
  new File(["%PDF-"], name, { type: "application/pdf" });
const filenames = (body: FormData) =>
  body.getAll("files").map((x) => (x as File).name);

describe("PDF 工作台新增工具", () => {
  it("合并队列沿用已打开的 PDF，可以调整顺序，修改队列后清除旧结果", async () => {
    const { w, state, submit, pickFiles, requests, revoke } = start(
      "merge",
      documentFile("cover.pdf"),
    );
    state.password.value = "不应传递";
    expect(w.get("button[type=submit]").attributes("disabled")).toBeDefined();
    await pickFiles(documentFile("appendix.pdf"), documentFile("body.pdf"));
    await w.get('[aria-label="上移第 3 个文件"]').trigger("click");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/pages/merge");
    expect(filenames(requests[0].body)).toEqual([
      "cover.pdf",
      "body.pdf",
      "appendix.pdf",
    ]);
    expect(requests[0].body.has("file")).toBe(false);
    expect(requests[0].body.has("password")).toBe(false);
    expect(w.get("[download]").attributes("href")).toBe("blob:operation");
    await w.get('[aria-label="移除第 2 个文件"]').trigger("click");
    expect(w.find("[download]").exists()).toBe(false);
    expect(revoke).toHaveBeenCalledWith("blob:operation");
  });

  it("没有主文件也能合并，切换预览不改变已选队列", async () => {
    const { w, state, submit, pickFiles, requests } = start("merge");
    await pickFiles(documentFile("a.pdf"), documentFile("b.pdf"));
    expect(w.get("button[type=submit]").attributes("disabled")).toBeUndefined();
    state.select(documentFile("old.pdf"));
    await flushPromises();
    state.select(documentFile("new.pdf"));
    await flushPromises();
    await submit();
    expect(filenames(requests[0].body)).toEqual(["a.pdf", "b.pdf"]);
  });

  it("图片直接组成 PDF；错误类型、超过上限都不破坏原队列", async () => {
    const { w, submit, pickFiles, requests } = start("images-to-pdf");
    await pickFiles(new File(["p"], "07.png"), new File(["j"], "04.JPEG"));
    await pickFiles(documentFile("bad.pdf"));
    expect(w.get('[role="alert"]').text()).toContain("bad.pdf");
    await pickFiles(
      ...Array.from({ length: 19 }, (_, i) => new File(["x"], i + ".jpg")),
    );
    expect(w.get('[role="alert"]').text()).toContain("20");
    expect(w.findAll("ol li")).toHaveLength(2);
    await w.get('[aria-label="下移第 1 个文件"]').trigger("click");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/convert/images-to-pdf");
    expect(filenames(requests[0].body)).toEqual(["04.JPEG", "07.png"]);
  });

  it("批注写入选定页，不上传打开密码或空白批注", async () => {
    const { w, state, submit, requests } = start(
      "annotate",
      documentFile("read.pdf"),
    );
    state.password.value = "不会使用";
    await w.get('input[type="number"]').setValue("2");
    await w.get("textarea").setValue("   ");
    await submit();
    expect(requests).toHaveLength(0);
    await w.get("textarea").setValue("请复核第 3 行");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/annotations");
    expect(requests[0].body.get("page")).toBe("2");
    expect(requests[0].body.get("text")).toBe("请复核第 3 行");
    expect(requests[0].body.has("password")).toBe(false);
  });

  it("拆分按给定切点提交；后端失败不会出现下载按钮", async () => {
    const { w, submit, requests } = start(
      "split",
      documentFile("bundle.pdf"),
      Response.json({ message: "切分位置超过文档页数" }, { status: 400 }),
    );
    await w.get('input[placeholder="例如 2,5"]').setValue("2,5");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/pages/split");
    expect(requests[0].body.get("cuts")).toBe("2,5");
    expect(w.get(".error").text()).toBe("切分位置超过文档页数");
    expect(w.find("[download]").exists()).toBe(false);
  });

  it("页面整理保留给定顺序并提交所选顺时针角度", async () => {
    const { w, submit, requests } = start(
      "organize",
      documentFile("manual.pdf"),
    );
    await w.get('input[placeholder="例如 3,1-2"]').setValue("3,1-2");
    await w.get("select").setValue("90");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/pages/organize");
    expect(requests[0].body.get("rotation")).toBe("90");
    expect(requests[0].body.get("pages")).toBe("3,1-2");
  });

  it("PDF 按所选范围渲染 JPEG，已确认的密码只随该文档上传", async () => {
    const { w, submit, requests } = start(
      "pdf-to-images",
      documentFile("sheet.pdf"),
    );
    await w.get('.field input[type="password"]').setValue("文档密码");
    await w.get(".confirm-password").trigger("click");
    await w.get('input[placeholder="全部页，例如 1,3-5"]').setValue("2-4");
    await w.get("select").setValue("JPEG");
    await submit();
    const { url, body } = requests[0];
    expect(url).toBe("/api/v1/pdf/convert/pdf-to-images");
    expect(body.get("format")).toBe("JPEG");
    expect(body.get("pages")).toBe("2-4");
    expect(body.get("password")).toBe("文档密码");
    expect((body.get("file") as File).name).toBe("sheet.pdf");
    expect(body.has("files")).toBe(false);
  });

  it("Word 转 PDF 使用单独的 DOCX 文件，不发送 PDF 打开密码", async () => {
    const word = new File(["PK"], "合同.docx");
    const { w, state, submit, requests } = start("word-to-pdf", word);
    state.password.value = "不用发送";
    expect(w.get("button[type=submit]").text()).toContain("转换为 PDF");
    await submit();
    const { url, body } = requests[0];
    expect(url).toBe("/api/v1/pdf/convert/word-to-pdf");
    expect((body.get("file") as File).name).toBe("合同.docx");
    expect(body.has("files")).toBe(false);
    expect(body.has("password")).toBe(false);
  });

  it("PDF 转 Word 发送选定页并按 DOCX 文件名下载", async () => {
    const { w, submit, requests } = start(
      "pdf-to-word",
      documentFile("source.pdf"),
      new Response("word", {
        headers: {
          "Content-Type":
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
          "Content-Disposition": 'attachment; filename="pdf-converted.docx"',
        },
      }),
    );
    await w.get('input[placeholder="全部页，例如 1,3-5"]').setValue("2-4");
    await submit();
    expect(requests[0].url).toBe("/api/v1/pdf/convert/pdf-to-word");
    expect(requests[0].body.get("pages")).toBe("2-4");
    expect(w.get("a[download]").attributes("download")).toBe(
      "pdf-converted.docx",
    );
  });
});
