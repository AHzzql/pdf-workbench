import { useEffect, useState } from "react";
import { getDocument, GlobalWorkerOptions, type PDFDocumentProxy } from "pdfjs-dist";
import workerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url";

GlobalWorkerOptions.workerSrc = workerUrl;

export function usePdfDocument(file: File | null, password: string) {
  const [doc, setDoc] = useState<PDFDocumentProxy | null>(null);
  const [pages, setPages] = useState(0);
  const [pageWidth, setPageWidth] = useState(0);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    let cancelled = false;
    let task: ReturnType<typeof getDocument> | null = null;
    setError("");
    setDoc(null);
    setPages(0);
    setPageWidth(0);
    if (!file) {
      setLoading(false);
      return;
    }
    setLoading(true);
    void (async () => {
      try {
        const data = new Uint8Array(await file.arrayBuffer());
        if (cancelled) return;
        task = getDocument({ data, password });
        const pdf = await task.promise;
        if (cancelled) {
          void task.destroy();
          return;
        }
        const first = await pdf.getPage(1);
        setPageWidth(first.getViewport({ scale: 1 }).width);
        setDoc(pdf);
        setPages(pdf.numPages);
      } catch (reason) {
        if (cancelled) return;
        const error = reason as Error & { name?: string; code?: number };
        setError(
          error.name === "PasswordException"
            ? error.code === 1
              ? "此 PDF 需要打开密码，请在工单填写后确认"
              : "打开密码不正确，请修改后重试"
            : "预览加载失败，请确认文件完整",
        );
      } finally {
        if (!cancelled) setLoading(false);
      }
    })();
    return () => {
      cancelled = true;
      void task?.destroy();
    };
  }, [file, password]);

  return { doc, pages, pageWidth, error, loading };
}

/** 把某一页绘制到 canvas，返回渲染后的尺寸。 */
export async function paintPage(
  doc: PDFDocumentProxy,
  number: number,
  canvas: HTMLCanvasElement,
  scale: number,
) {
  const page = await doc.getPage(number);
  const viewport = page.getViewport({ scale });
  const ratio = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = Math.floor(viewport.width * ratio);
  canvas.height = Math.floor(viewport.height * ratio);
  canvas.style.width = `${Math.floor(viewport.width)}px`;
  canvas.style.height = `${Math.floor(viewport.height)}px`;
  const task = page.render({
    canvas,
    viewport,
    transform: ratio === 1 ? undefined : [ratio, 0, 0, ratio, 0, 0],
  });
  await task.promise;
  return { width: viewport.width, height: viewport.height, viewport };
}