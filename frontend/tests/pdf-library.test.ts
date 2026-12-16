import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { effectScope } from "vue";
import { flushPromises } from "@vue/test-utils";
import { usePdfLibrary } from "../src/composables/usePdfLibrary";
import { useAccount } from "../src/composables/useAccount";
import { workspaceFetch } from "../src/api/ai";

vi.mock("../src/api/ai", () => ({ AI_BASE: "/ai", workspaceFetch: vi.fn() }));
const request = vi.mocked(workspaceFetch);
const old = { id: "a", name: "a.pdf", size: 1, createdAt: 1 };
const fresh = { ...old, id: "b", name: "b.pdf" };
let scope: ReturnType<typeof effectScope>;
let library: ReturnType<typeof usePdfLibrary>;
beforeEach(async () => {
  useAccount().user.value = {
    id: "space",
    email: "test@example.test",
    displayName: "甲",
  };
  scope = effectScope();
  request.mockResolvedValueOnce(Response.json([old]));
  library = scope.run(usePdfLibrary)!;
  await flushPromises();
});
afterEach(() => {
  scope.stop();
  useAccount().user.value = null;
  request.mockReset();
});
function delayRequest() {
  let finish!: (response: Response) => void;
  request.mockReturnValueOnce(
    new Promise((resolve) => {
      finish = resolve;
    }),
  );
  return finish;
}
it("删除成功后，旧刷新不能恢复记录", async () => {
  const finish = delayRequest();
  library.refresh("space");
  request.mockResolvedValueOnce(new Response(null, { status: 204 }));
  await library.remove(old);
  finish(Response.json([old]));
  await flushPromises();
  expect(library.entries.value).toEqual([]);
  expect(library.loading.value).toBe(false);
});
it("连续刷新只采纳最后一次，过期请求不影响加载状态", async () => {
  const first = delayRequest();
  const last = delayRequest();
  library.refresh("space");
  library.refresh("space");
  first(Response.json([]));
  await flushPromises();
  expect(library.loading.value).toBe(true);
  expect(library.entries.value).toEqual([old]);
  last(Response.json([fresh]));
  await flushPromises();
  expect(library.entries.value).toEqual([fresh]);
});
it("并发保存和刷新不重复插入同一记录，同一文件只上传一次", async () => {
  const save = delayRequest();
  const file = new File(["b"], fresh.name);
  const pending = library.save(file);
  await library.save(file);
  await flushPromises();
  request.mockResolvedValueOnce(Response.json([fresh, old]));
  library.refresh("space");
  await flushPromises();
  save(Response.json(fresh));
  await pending;
  expect(library.entries.value).toEqual([fresh, old]);
  expect(request.mock.calls.filter((c) => c[1] === "POST")).toHaveLength(1);
});
it("切出再返回同一账户时，旧请求不能写入新空间", async () => {
  const finish = delayRequest();
  library.refresh("space");
  request
    .mockResolvedValueOnce(Response.json([]))
    .mockResolvedValueOnce(Response.json([fresh]));
  const user = useAccount().user;
  const original = user.value!;
  user.value = { ...original, id: "other" };
  user.value = original;
  await flushPromises();
  finish(Response.json([old]));
  await flushPromises();
  expect(library.entries.value).toEqual([fresh]);
});
it("刷新中发现已保存文件并删除后，迟到的保存结果不能使它重新出现", async () => {
  const finish = delayRequest();
  const file = new File(["b"], fresh.name);
  const pending = library.save(file);
  await flushPromises();
  request.mockResolvedValueOnce(Response.json([fresh, old]));
  library.refresh("space");
  await flushPromises();
  request.mockResolvedValueOnce(new Response(null, { status: 204 }));
  await library.remove(fresh);
  finish(Response.json(fresh));
  await pending;
  expect(library.entries.value).toEqual([old]);
  expect(library.id(file)).toBeUndefined();
});
it("一批上传中成功的文件不掩盖另一份的失败", async () => {
  request
    .mockRejectedValueOnce(new Error("空间已满"))
    .mockResolvedValueOnce(Response.json(fresh));
  await Promise.all([
    library.save(new File(["x"], "x.pdf")),
    library.save(new File(["b"], fresh.name)),
  ]);
  expect(library.entries.value).toEqual([fresh, old]);
  expect(library.error.value).toContain("x.pdf");
  expect(library.saving.size).toBe(0);
});
