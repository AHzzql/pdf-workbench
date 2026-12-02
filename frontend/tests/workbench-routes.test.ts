import { describe, expect, it, vi } from "vitest";
import router from "../src/router";
import { tools } from "../src/config/workbenchTools";

vi.mock("../src/components/PdfPreview.vue", () => ({ default: {} }));

describe("工作台书签与导航", () => {
  it.each([
    "annotate",
    "merge",
    "split",
    "organize",
    "pdf-to-images",
    "images-to-pdf",
    "word-to-pdf",
    "pdf-to-word",
  ])("直接打开 /%s 时不重定向，工具出现在目录中", async (id) => {
    await router.push("/" + id);
    expect(router.currentRoute.value.params.tool).toBe(id);
    expect(tools.filter((tool) => tool.id === id)).toHaveLength(1);
  });

  it("现有工具仍可直接打开，未知书签回到文本工具", async () => {
    for (const id of [
      "text",
      "tables",
      "images",
      "encrypt",
      "signatures",
      "watermark",
      "info",
    ]) {
      await router.push("/" + id);
      expect(router.currentRoute.value.params.tool).toBe(id);
    }
    await router.push("/not-a-tool");
    expect(router.currentRoute.value.path).toBe("/text");
  });
});
