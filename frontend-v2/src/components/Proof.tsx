import { useMemo, useState } from "react";
import { jobById } from "../jobs";
import { runPdf } from "../lib/api";
import { getWorkspace, update, useWorkspace } from "../store";
import type {
  DocumentInfo,
  Download,
  SearchMatch,
  SignatureResult,
  TableData,
  TextResult,
} from "../types";
import { Icon } from "./Icons";

const STATUS: Record<string, string> = {
  VALID: "有效",
  INVALID: "无效",
  UNKNOWN: "未知",
  EXPIRED: "已过期",
  NOT_YET_VALID: "尚未生效",
  TRUSTED: "可信",
  UNTRUSTED: "不可信",
  NOT_EVALUATED: "未评估",
};

function triggerDownload(download: Download) {
  const anchor = document.createElement("a");
  anchor.href = download.url;
  anchor.download = download.name;
  anchor.click();
}

function Slip({ download }: { download: Download }) {
  return (
    <a
      className="slip"
      href={download.url}
      download={download.name}
      aria-label={`下载 ${download.name}`}
    >
      <span className="slip__stamp">交付</span>
      <span style={{ minWidth: 0 }}>
        <strong>作业产物已就绪</strong>
        <small>{download.name}</small>
        {download.note ? <small>{download.note}</small> : null}
      </span>
      <Icon name="download" />
    </a>
  );
}

function TextProof({ result }: { result: TextResult }) {
  const [tab, setTab] = useState<"text" | "blocks">("text");
  return (
    <>
      <div className="proof-tabs" style={{ marginBottom: 10 }}>
        <button
          type="button"
          aria-selected={tab === "text"}
          onClick={() => setTab("text")}
        >
          正文
        </button>
        <button
          type="button"
          aria-selected={tab === "blocks"}
          onClick={() => setTab("blocks")}
        >
          文本块
        </button>
      </div>
      {result.pages.length === 0 ? (
        <p className="count">所选范围没有页面</p>
      ) : null}
      {result.pages.map((page) => (
        <section className="proof-section" key={page.page}>
          <h3>
            第 {page.page} 页 · {page.blocks.length} 块
          </h3>
          {tab === "text" ? (
            page.text ? (
              <pre className="code">{page.text}</pre>
            ) : (
              <p className="count">本页没有可提取文本</p>
            )
          ) : (
            <div className="records">
              {page.blocks.slice(0, 80).map((block, index) => (
                <button
                  type="button"
                  key={index}
                  className="record"
                  onClick={() =>
                    update({ selection: { page: page.page, bounds: [block.bounds] } })
                  }
                >
                  <b>
                    {block.font} · {block.fontSize.toFixed(1)}pt ·{" "}
                    {block.start}–{block.end}
                  </b>
                  {block.text.slice(0, 180)}
                </button>
              ))}
              {page.blocks.length > 80 ? (
                <p className="count">仅显示前 80 块，共 {page.blocks.length} 块</p>
              ) : null}
            </div>
          )}
          {page.diagnostics.length ? (
            <p className="field-note">{page.diagnostics.join(" · ")}</p>
          ) : null}
        </section>
      ))}
    </>
  );
}

function SearchProof({ matches }: { matches: SearchMatch[] }) {
  return (
    <>
      <p className="count">{matches.length} 处命中</p>
      <div className="records">
        {matches.map((match, index) => (
          <button
            type="button"
            key={index}
            className="record"
            onClick={() =>
              update({ selection: { page: match.page, bounds: match.bounds } })
            }
          >
            <b>
              第 {match.page} 页 · {match.start}–{match.end}
            </b>
            {match.text}
          </button>
        ))}
      </div>
    </>
  );
}

function TableProof({ tables }: { tables: TableData[] }) {
  const [busy, setBusy] = useState(-1);
  async function exportCsv(index: number) {
    const current = getWorkspace();
    if (!current.file || busy >= 0) return;
    setBusy(index);
    try {
      const { download } = await runPdf("tables/csv", current.file, {
        pages: current.values.pages as string,
        tableIndex: index,
      });
      if (download) {
        update({ download });
        triggerDownload(download);
      }
    } catch {
      update({ error: "CSV 导出失败，请稍后重试" });
    } finally {
      setBusy(-1);
    }
  }
  if (!tables.length)
    return <p className="count">未发现规则网格表格</p>;
  return (
    <>
      {tables.map((table, index) => (
        <section className="proof-section" key={index}>
          <h3>
            表格 {index + 1} · 第 {table.page} 页 · {table.rows.length} 行
          </h3>
          <div style={{ display: "flex", gap: 8, marginBottom: 8 }}>
            <button
              type="button"
              className="btn btn--sm"
              disabled={busy >= 0}
              onClick={() => void exportCsv(index)}
            >
              <Icon name="download" />
              {busy === index ? "导出中…" : "导出 CSV"}
            </button>
            <button
              type="button"
              className="btn btn--sm"
              onClick={() =>
                update({
                  selection: { page: table.page, bounds: [table.bounds] },
                })
              }
            >
              定位表格
            </button>
          </div>
          <div style={{ overflowX: "auto" }}>
            <table className="data-table">
              <tbody>
                {table.rows.map((row, rowIndex) => (
                  <tr key={rowIndex}>
                    {row.map((cell, cellIndex) => (
                      <td key={cellIndex}>{cell}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      ))}
    </>
  );
}

function SignatureProof({ signatures }: { signatures: SignatureResult[] }) {
  if (!signatures.length) return <p className="count">文档没有数字签名</p>;
  return (
    <>
      {signatures.map((signature, index) => (
        <section className="proof-section" key={index}>
          <h3>
            签名 {index + 1} · {signature.name || "未命名"}
          </h3>
          <div className="record">
            <b>{signature.signer || "未知签署人"}</b>
            <div className="sig-status">
              <span data-ok={signature.integrity === "VALID"}>
                完整性 {STATUS[signature.integrity] ?? signature.integrity}
              </span>
              <span data-ok={signature.certificateValidity === "VALID"}>
                证书 {STATUS[signature.certificateValidity] ?? signature.certificateValidity}
              </span>
              <span data-ok={signature.trustStatus === "TRUSTED"}>
                信任 {STATUS[signature.trustStatus] ?? signature.trustStatus}
              </span>
              <span data-ok={signature.hasLaterRevision !== true}>
                {signature.hasLaterRevision ? "存在后续修订" : "无后续修订"}
              </span>
              <span data-ok={signature.revocationChecked}>
                {signature.revocationChecked ? "已查吊销" : "未查吊销"}
              </span>
            </div>
            {signature.algorithm ? (
              <dl className="meta">
                <dt>算法</dt>
                <dd>{signature.algorithm}</dd>
                {signature.certificate ? (
                  <>
                    <dt>主体</dt>
                    <dd>{signature.certificate.subject}</dd>
                    <dt>签发者</dt>
                    <dd>{signature.certificate.issuer}</dd>
                    <dt>有效期</dt>
                    <dd>
                      {signature.certificate.notBefore} →{" "}
                      {signature.certificate.notAfter}
                    </dd>
                  </>
                ) : null}
              </dl>
            ) : null}
            {signature.reason ? (
              <p className="field-note">{signature.reason}</p>
            ) : null}
          </div>
        </section>
      ))}
    </>
  );
}

const INFO_TABS = {
  metadata: "元数据",
  bookmarks: "书签",
  annotations: "批注",
  xmp: "XMP",
  diagnostics: "诊断",
} as const;

type InfoTab = keyof typeof INFO_TABS;

function InfoProof({ info }: { info: DocumentInfo }) {
  const [tab, setTab] = useState<InfoTab>("metadata");
  return (
    <>
      <div className="proof-tabs" style={{ marginBottom: 10 }}>
        {(Object.keys(INFO_TABS) as InfoTab[]).map((key) => (
          <button
            key={key}
            type="button"
            aria-selected={tab === key}
            onClick={() => setTab(key)}
          >
            {INFO_TABS[key]}
          </button>
        ))}
      </div>
      <div className="figures">
        <div>
          <small>页数</small>
          <strong>{info.pageCount}</strong>
        </div>
        <div>
          <small>书签</small>
          <strong>{info.bookmarks.length}</strong>
        </div>
        <div>
          <small>批注</small>
          <strong>{info.annotations.length}</strong>
        </div>
      </div>
      {tab === "metadata" ? (
        <>
          <dl className="meta">
            {Object.entries(info.standardMetadata).map(([key, value]) => (
              <div key={key} style={{ display: "contents" }}>
                <dt>{key}</dt>
                <dd>{value || "—"}</dd>
              </div>
            ))}
          </dl>
          {Object.keys(info.customMetadata).length ? (
            <dl className="meta">
              {Object.entries(info.customMetadata).map(([key, value]) => (
                <div key={key} style={{ display: "contents" }}>
                  <dt>{key}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
          ) : (
            <p className="count">没有自定义元数据</p>
          )}
        </>
      ) : null}
      {tab === "bookmarks" ? (
        info.bookmarks.length ? (
          <ul style={{ listStyle: "none", padding: 0, margin: 0 }}>
            {info.bookmarks.map((bookmark, index) => (
              <li key={index} style={{ padding: "4px 0" }}>
                {bookmark.page ? (
                  <button
                    type="button"
                    className="quote-link"
                    onClick={() => update({ page: bookmark.page! })}
                    style={{
                      background: "none",
                      borderBottom: "1px solid var(--hair)",
                      font: "inherit",
                      textAlign: "left",
                    }}
                  >
                    {bookmark.title} · 第 {bookmark.page} 页
                  </button>
                ) : (
                  bookmark.title
                )}
              </li>
            ))}
          </ul>
        ) : (
          <p className="count">没有书签</p>
        )
      ) : null}
      {tab === "annotations" ? (
        info.annotations.length ? (
          <div className="records">
            {info.annotations.map((annotation, index) => (
              <button
                type="button"
                className="record"
                key={index}
                disabled={!annotation.bounds}
                onClick={() =>
                  annotation.bounds &&
                  update({
                    selection: {
                      page: annotation.page,
                      bounds: [annotation.bounds],
                    },
                  })
                }
              >
                <b>
                  第 {annotation.page} 页 · {annotation.type} ·{" "}
                  {annotation.author || "匿名"}
                </b>
                {annotation.contents || "无文本内容"}
              </button>
            ))}
          </div>
        ) : (
          <p className="count">没有批注</p>
        )
      ) : null}
      {tab === "xmp" ? (
        info.xmp ? (
          <pre className="code">{info.xmp}</pre>
        ) : (
          <p className="count">没有 XMP 元数据</p>
        )
      ) : null}
      {tab === "diagnostics" ? (
        info.diagnostics.length ? (
          <div className="records">
            {info.diagnostics.map((message, index) => (
              <p className="record" key={index}>
                {message}
              </p>
            ))}
          </div>
        ) : (
          <p className="count">没有诊断信息</p>
        )
      ) : null}
    </>
  );
}

function DeliveryProof() {
  const { download, completed } = useWorkspace();
  if (download) return <Slip download={download} />;
  return (
    <div className="proof-empty">
      <strong>{completed ? "作业完成" : "等待交付"}</strong>
      <span>{completed ? "本次作业没有文件产物" : "运行后可下载成品"}</span>
    </div>
  );
}

export function Proof() {
  const { jobId, result, completed, busy, download } = useWorkspace();
  const job = jobById(jobId);

  const status = busy ? "作业中" : completed ? "已完成" : "待运行";

  const body = useMemo(() => {
    if (busy)
      return (
        <div className="proof-empty">
          <strong>作业进行中</strong>
          <span>PRESS 正在处理文档…</span>
        </div>
      );
    if (!completed || result === null) {
      if (download) return <Slip download={download} />;
      return (
        <div className="proof-empty">
          <strong>PROOF</strong>
          <span>运行作业后，校样会出现在这里</span>
        </div>
      );
    }
    switch (job.proof) {
      case "text":
        return <TextProof result={result as TextResult} />;
      case "search":
        return <SearchProof matches={result as SearchMatch[]} />;
      case "tables":
        return <TableProof tables={result as TableData[]} />;
      case "signatures":
        return <SignatureProof signatures={result as SignatureResult[]} />;
      case "info":
        return <InfoProof info={result as DocumentInfo} />;
      default:
        return <DeliveryProof />;
    }
  }, [busy, completed, result, download, job.proof]);

  return (
    <section className="proof" aria-label="校样与结果">
      <header className="proof-head">
        <span className="section-tag">
          <i>B</i> PROOF · 校样
        </span>
        <span className="mono" style={{ fontSize: 9, color: "var(--ink-4)" }}>
          {job.en}
        </span>
        <span className="stage-spacer" />
        <span
          className={`stamp${completed ? " stamp--blue" : " stamp--plain"}`}
          role="status"
        >
          {status}
        </span>
      </header>
      <div className="proof-body">{body}</div>
    </section>
  );
}