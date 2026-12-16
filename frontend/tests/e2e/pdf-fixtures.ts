import { expect, type APIRequestContext } from "@playwright/test";
import { readFile } from "node:fs/promises";
import path from "node:path";

// 从同一份基础测试文档生成实际输入，避免依赖开发机上手工保存的中间文件。
export const samplePath = path.resolve(
  "../backend/target/verification/api-sample.pdf",
);
export async function mergedPages(request: APIRequestContext, count: number) {
  const bytes = new Uint8Array(await readFile(samplePath));
  const files = new FormData();
  for (let page = 1; page <= count; page++) {
    files.append(
      "files",
      new Blob([bytes], { type: "application/pdf" }),
      `page-${page}.pdf`,
    );
  }
  const merged = await request.post("/api/v1/pdf/pages/merge", {
    multipart: files,
  });
  expect(merged.ok()).toBeTruthy();
  return {
    name: "merged.pdf",
    mimeType: "application/pdf",
    buffer: await merged.body(),
  };
}

export async function encryptedSample(request: APIRequestContext) {
  const encrypted = await request.post("/api/v1/pdf/encrypt", {
    multipart: {
      file: {
        name: "sample.pdf",
        mimeType: "application/pdf",
        buffer: await readFile(samplePath),
      },
      userPassword: "correct-password",
      ownerPassword: "fixture-owner-password",
    },
  });
  expect(encrypted.ok()).toBeTruthy();
  return {
    name: "encrypted.pdf",
    mimeType: "application/pdf",
    buffer: await encrypted.body(),
  };
}
