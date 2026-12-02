import {
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type DragEvent,
} from "react";
import type { PDFDocumentProxy } from "pdfjs-dist";
import { paintPage, usePdfDocument } from "../lib/pdf";
import type { Selection } from "../types";
import { actions, useWorkspace } from "../store";
import { Icon } from "./Icons";

function Sheet({
  doc,
  number,
  scale,
  selection,
}: {
  doc: PDFDocumentProxy;
  number: number;
  scale: number;
  selection: Selection | null;
}) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const queue = useRef<Promise<void>>(Promise.resolve());
  const [hits, setHits] = useState<
    { left: number; top: number; width: number; height: number }[]
  >([]);

  useEffect(() => {
    let cancelled = false;
    const element = canvas.current;
    if (!element) return;
    setHits([]);
    queue.current = queue.current
      .then(async () => {
        await paintPage(doc, number, element, scale);
        if (cancelled || !selection || selection.page !== number) return;
        const page = await doc.getPage(number);
        const viewport = page.getViewport({ scale });
        const next = selection.bounds.map((rect) => {
          const [x1, y1] = viewport.convertToViewportPoint(rect.x, rect.y);
          const [x2, y2] = viewport.convertToViewportPoint(
            rect.x + rect.width,
            rect.y + rect.height,
          );
          return {
            left: Math.min(x1!, x2!) + 1.5,
            top: Math.min(y1!, y2!) + 1.5,
            width: Math.abs(x2! - x1!),
            height: Math.abs(y2! - y1!),
          };
        });
        if (!cancelled) setHits(next);
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [doc, number, scale, selection]);

  return (
    <div className="sheet-wrap">
      <canvas ref={canvas} aria-label={`PDF 第 ${number} 页`} />
      {hits.map((hit, index) => (
        <span key={index} className="hit" style={hit} />
      ))}
    </div>
  );
}

function Thumb({
  doc,
  number,
  current,
}: {
  doc: PDFDocumentProxy;
  number: number;
  current: boolean;
}) {
  const box = useRef<HTMLButtonElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const element = canvas.current;
    const holder = box.current;
    if (!element || !holder) return;
    let cancelled = false;
    const observer = new IntersectionObserver(
      (entries) => {
        if (!entries[0]?.isIntersecting || ready) return;
        void (async () => {
          const page = await doc.getPage(number);
          const base = page.getViewport({ scale: 1 });
          if (cancelled) return;
          await paintPage(doc, number, element, 50 / base.width);
          if (!cancelled) setReady(true);
        })().catch(() => undefined);
      },
      { root: holder.closest(".thumbs"), rootMargin: "160px" },
    );
    observer.observe(holder);
    return () => {
      cancelled = true;
      observer.disconnect();
    };
  }, [doc, number, ready]);

  return (
    <button
      ref={box}
      type="button"
      className="thumb"
      aria-current={current}
      aria-label={`跳到第 ${number} 页`}
      onClick={() => actions.setPage(number)}
    >
      <canvas ref={canvas} />
      <b>{number}</b>
    </button>
  );
}

export function Stage() {
  const { file, password, page, zoom, selection, stageHeight } = useWorkspace();
  const { doc, pages, pageWidth, error, loading } = usePdfDocument(
    file,
    password,
  );
  const body = useRef<HTMLDivElement>(null);
  const picker = useRef<HTMLInputElement>(null);
  const [available, setAvailable] = useState(0);
  const [dragging, setDragging] = useState(false);

  useEffect(() => {
    const element = body.current;
    if (!element) return;
    const measure = () => setAvailable(Math.max(120, element.clientWidth - 44));
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    measure();
    return () => observer.disconnect();
  }, []);

  const scale =
    zoom === "fit"
      ? Math.min(2.2, Math.max(0.2, pageWidth ? available / pageWidth : 1))
      : zoom;

  function drop(event: DragEvent<HTMLElement>) {
    event.preventDefault();
    setDragging(false);
    const next = event.dataTransfer.files?.[0];
    if (!next) return;
    if (next.type === "application/pdf" || next.name.toLowerCase().endsWith(".pdf"))
      actions.loadFile(next);
    else actions.toast("请拖入 PDF 文件");
  }

  return (
    <section
      className={`stage${dragging ? " dragging" : ""}`}
      style={{ "--stage-h": `${stageHeight}%` } as CSSProperties}
      aria-label="台面"
      onDragOver={(event) => {
        event.preventDefault();
        setDragging(true);
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={drop}
    >
      <div className="stage-head">
        <span className="section-tag">
          <i>A</i> SHEET · 台面
        </span>
        {doc ? (
          <>
            <div className="pager">
              <button
                type="button"
                aria-label="上一页"
                disabled={page <= 1}
                onClick={() => actions.setPage(page - 1)}
              >
                <Icon name="left" />
              </button>
              <b>
                {Math.min(page, pages)} / {pages}
              </b>
              <button
                type="button"
                aria-label="下一页"
                disabled={page >= pages}
                onClick={() => actions.setPage(page + 1)}
              >
                <Icon name="right" />
              </button>
            </div>
            <div className="zoomer">
              <select
                aria-label="缩放比例"
                value={String(zoom)}
                onChange={(event) =>
                  actions.setZoom(
                    event.target.value === "fit"
                      ? "fit"
                      : Number(event.target.value),
                  )
                }
              >
                <option value="fit">适应宽度</option>
                <option value="0.75">75%</option>
                <option value="1">100%</option>
                <option value="1.25">125%</option>
                <option value="1.5">150%</option>
              </select>
            </div>
          </>
        ) : (
          <span className="mono" style={{ fontSize: 9.5, color: "var(--ink-3)" }}>
            未上纸
          </span>
        )}
        <span className="stage-spacer" />
        <button
          type="button"
          className="btn btn--ghost btn--sm"
          onClick={() => picker.current?.click()}
        >
          <Icon name="upload" />
          {file ? "换纸" : "上纸"}
        </button>
        <input
          ref={picker}
          type="file"
          accept=".pdf,application/pdf"
          aria-label="选择 PDF 文件"
          style={{ display: "none" }}
          onChange={(event) => {
            const next = event.target.files?.[0];
            if (next) actions.loadFile(next);
            event.target.value = "";
          }}
        />
      </div>

      <div ref={body} className="stage-body">
        {!file ? (
          <div className="dropzone">
            <div className="dropzone__stack" aria-hidden="true">
              <i />
              <i />
              <i>PDF</i>
            </div>
            <span className="eyebrow">STEP 01 / 上纸</span>
            <h2>把 PDF 放到台面上</h2>
            <p>拖进来，或点下面的按钮选择文件。所有作业只读取，不改原文件。</p>
            <button
              type="button"
              className="btn btn--ink"
              onClick={() => picker.current?.click()}
            >
              <Icon name="upload" />
              选择 PDF
            </button>
            <small>最大 50 MiB · 普通作业 300 页 · AI 阅读 200 页</small>
          </div>
        ) : loading ? (
          <p className="stage-msg">正在上纸… LOADING</p>
        ) : error ? (
          <p className="stage-msg stage-msg--error" role="status">
            {error}
          </p>
        ) : doc ? (
          <Sheet
            doc={doc}
            number={Math.min(page, pages) || 1}
            scale={scale}
            selection={selection}
          />
        ) : null}
      </div>

      {doc && pages > 1 ? (
        <div className="thumbs" aria-label="页面缩略图">
          {Array.from({ length: pages }, (_, index) => (
            <Thumb
              key={index + 1}
              doc={doc}
              number={index + 1}
              current={page === index + 1}
            />
          ))}
        </div>
      ) : null}
    </section>
  );
}