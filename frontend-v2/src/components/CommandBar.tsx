import { useEffect, useMemo, useRef, useState } from "react";
import { JOBS } from "../jobs";
import { actions, update, useWorkspace } from "../store";
import { Icon } from "./Icons";

type Entry = {
  key: string;
  group: "作业" | "操作";
  label: string;
  hint: string;
  index: string;
  run: () => void;
};

export function CommandBar() {
  const { cmdOpen, jobId } = useWorkspace();
  const [query, setQuery] = useState("");
  const [cursor, setCursor] = useState(0);
  const input = useRef<HTMLInputElement>(null);
  const picker = useRef<HTMLInputElement>(null);

  const entries = useMemo<Entry[]>(() => {
    const jobs = JOBS.map<Entry>((job) => ({
      key: job.id,
      group: "作业",
      label: job.title,
      hint: job.id === jobId ? "当前作业" : job.blurb,
      index: job.plate,
      run: () => actions.selectJob(job.id),
    }));
    return [
      ...jobs,
      {
        key: "file",
        group: "操作",
        label: "上纸 / 换一份 PDF",
        hint: "打开文件选择",
        index: "↑",
        run: () => picker.current?.click(),
      },
      {
        key: "run",
        group: "操作",
        label: "运行当前作业",
        hint: "等同 ⌘ ↵",
        index: "▶",
        run: () => void actions.run(),
      },
      {
        key: "note",
        group: "操作",
        label: "打开 AI 便签",
        hint: "就当前文档提问",
        index: "✦",
        run: () => update({ noteOpen: true }),
      },
      {
        key: "account",
        group: "操作",
        label: "账户与登录",
        hint: "资料、密码、退出",
        index: "◎",
        run: () => update({ accountOpen: true }),
      },
    ];
  }, [jobId]);

  const results = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    if (!keyword) return entries;
    return entries.filter((entry) =>
      `${entry.label}${entry.hint}`.toLowerCase().includes(keyword),
    );
  }, [entries, query]);

  useEffect(() => {
    if (!cmdOpen) return;
    setQuery("");
    setCursor(Math.max(0, entries.findIndex((entry) => entry.key === jobId)));
    const timer = window.setTimeout(() => input.current?.focus(), 10);
    return () => window.clearTimeout(timer);
  }, [cmdOpen, entries, jobId]);

  useEffect(() => {
    if (cursor > results.length - 1) setCursor(0);
  }, [results, cursor]);

  if (!cmdOpen) return null;

  function choose(entry: Entry | undefined) {
    if (!entry) return;
    update({ cmdOpen: false });
    entry.run();
  }

  return (
    <div
      className="backdrop"
      role="presentation"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) update({ cmdOpen: false });
      }}
    >
      <div
        className="cmdk"
        role="dialog"
        aria-modal="true"
        aria-label="命令台"
        onKeyDown={(event) => {
          if (event.key === "Escape") {
            event.preventDefault();
            update({ cmdOpen: false });
          } else if (event.key === "ArrowDown") {
            event.preventDefault();
            setCursor((value) => (results.length ? (value + 1) % results.length : 0));
          } else if (event.key === "ArrowUp") {
            event.preventDefault();
            setCursor((value) =>
              results.length ? (value - 1 + results.length) % results.length : 0,
            );
          } else if (event.key === "Enter") {
            event.preventDefault();
            choose(results[cursor]);
          }
        }}
      >
        <div className="cmdk__head">
          <Icon name="search" />
          <input
            ref={input}
            value={query}
            placeholder="搜索作业或操作…"
            aria-label="搜索作业或操作"
            onChange={(event) => setQuery(event.target.value)}
          />
          <kbd>ESC</kbd>
        </div>
        <div className="cmdk__list" role="listbox" aria-label="命令结果">
          {results.length === 0 ? (
            <p className="cmdk__empty">没有匹配的作业或操作</p>
          ) : null}
          {(["作业", "操作"] as const).map((group) => {
            const groupItems = results.filter((entry) => entry.group === group);
            if (!groupItems.length) return null;
            return (
              <div key={group}>
                <p className="cmdk__group">{group}</p>
                {groupItems.map((entry) => {
                  const index = results.indexOf(entry);
                  return (
                    <button
                      key={entry.key}
                      type="button"
                      role="option"
                      aria-selected={index === cursor}
                      className="cmdk__item"
                      onMouseMove={() => setCursor(index)}
                      onClick={() => choose(entry)}
                    >
                      <b>{entry.index}</b>
                      <span>{entry.label}</span>
                      <i>{entry.hint}</i>
                    </button>
                  );
                })}
              </div>
            );
          })}
        </div>
        <div className="cmdk__foot">
          <span>↑ ↓ 选择</span>
          <span>Enter 执行</span>
          <span>Esc 关闭</span>
        </div>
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
    </div>
  );
}