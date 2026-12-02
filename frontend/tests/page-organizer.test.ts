import { mount } from "@vue/test-utils";
import type { PDFDocumentProxy } from "pdfjs-dist";
import { describe, expect, it } from "vitest";
import PageOrganizer from "../src/components/PageOrganizer.vue";

const pdf = { numPages: 4 } as PDFDocumentProxy;
const start = (order: string) =>
  mount(PageOrganizer, {
    props: { pdf, order, rotation: 90 },
    global: { stubs: { PdfThumbnail: true } },
  });

describe("页面编辑器", () => {
  it("按输出顺序展示原页号并将重排、移除返回给表单", async () => {
    const panel = start("4,1-2");
    expect(
      panel.findAll(".page-tile footer > span").map((x) => x.text()),
    ).toEqual(["原第 4 页", "原第 1 页", "原第 2 页"]);
    await panel.get('[aria-label="前移原第 2 页"]').trigger("click");
    expect(panel.emitted("change")?.at(-1)).toEqual(["4,2,1"]);
    await panel.setProps({ order: "4,2,1" });
    await panel.get('[aria-label="移除原第 4 页"]').trigger("click");
    expect(panel.emitted("change")?.at(-1)).toEqual(["2,1"]);
    panel.unmount();
  });

  it("标示重复页，恢复后可以重新编辑全部页", async () => {
    const panel = start("1-3,3");
    expect(panel.get('[role="status"]').text()).toContain("不能重复");
    await panel.get(".organizer-bar button").trigger("click");
    expect(panel.emitted("change")?.at(-1)).toEqual(["1-4"]);
    await panel.setProps({ order: "1-4" });
    expect(panel.findAll(".page-tile")).toHaveLength(4);
    panel.unmount();
  });
});
