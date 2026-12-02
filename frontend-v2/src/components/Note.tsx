import { useEffect, useRef, useState } from "react";
import { ai } from "../lib/api";
import { actions, update, useWorkspace } from "../store";
import type { AiMessage, Conversation } from "../types";
import { Icon } from "./Icons";

export function Note() {
  const { noteOpen, file, password, user } = useWorkspace();
  const [configured, setConfigured] = useState<boolean | null>(null);
  const [docId, setDocId] = useState("");
  const [conversation, setConversation] = useState<Conversation | null>(null);
  const [messages, setMessages] = useState<AiMessage[]>([]);
  const [question, setQuestion] = useState("");
  const [busy, setBusy] = useState(false);
  const [stage, setStage] = useState("");
  const [error, setError] = useState("");
  const source = useRef<EventSource | null>(null);
  const body = useRef<HTMLDivElement>(null);

  const running = messages.find((message) => message.status === "RUNNING");

  useEffect(() => {
    if (!noteOpen || configured !== null) return;
    void ai
      .status()
      .then((result) => setConfigured(result.configured))
      .catch(() => setConfigured(false));
  }, [noteOpen, configured]);

  useEffect(() => {
    return () => {
      source.current?.close();
    };
  }, []);

  useEffect(() => {
    const element = body.current;
    if (!element) return;
    element.scrollTop = element.scrollHeight;
  }, [messages, stage]);

  function subscribe(runId: string) {
    source.current?.close();
    const events = ai.eventSource(runId);
    source.current = events;
    events.addEventListener("snapshot", (event) => {
      try {
        const snapshot = JSON.parse((event as MessageEvent).data) as {
          message: AiMessage;
          stage: string;
        };
        setStage(snapshot.stage ?? "");
        setMessages((current) => {
          const index = current.findIndex(
            (message) => message.id === snapshot.message.id,
          );
          if (index < 0) return [...current, snapshot.message];
          const next = [...current];
          next[index] = snapshot.message;
          return next;
        });
        if (snapshot.message.status !== "RUNNING") {
          events.close();
          setStage("");
        }
      } catch {
        setError("消息解析失败，请重新提问");
        events.close();
      }
    });
    events.onerror = () => {
      setStage("连接中断");
    };
  }

  async function send(text: string) {
    const prompt = text.trim();
    if (!prompt || busy) return;
    if (!file) {
      setError("请先在台面上放一份 PDF");
      return;
    }
    setBusy(true);
    setError("");
    try {
      let documentId = docId;
      if (!documentId) {
        setStage("正在解析文档…");
        const opened = await ai.openDocument(file, password);
        documentId = opened.id;
        setDocId(documentId);
      }
      let current = conversation;
      if (!current) {
        current = await ai.createConversation(documentId);
        setConversation(current);
      }
      setQuestion("");
      const message = await ai.ask(current.id, "AUTO", prompt);
      const list = await ai.messages(current.id);
      setMessages(list);
      subscribe(message.id);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "提问失败，请稍后重试");
    } finally {
      setBusy(false);
      setStage("");
    }
  }

  async function stop() {
    if (!running) return;
    try {
      const stopped = await ai.cancel(running.id);
      setMessages((current) =>
        current.map((message) =>
          message.id === stopped.id ? stopped : message,
        ),
      );
      source.current?.close();
      setStage("");
    } catch {
      setError("停止失败");
    }
  }

  return (
    <>
      {noteOpen ? null : (
        <button
          type="button"
          className="note-launch"
          aria-label="打开 AI 便签"
          onClick={() => update({ noteOpen: true })}
        >
          <span aria-hidden="true" style={{ fontSize: 20 }}>
            ✦
          </span>
          {running ? <i /> : null}
        </button>
      )}

      {noteOpen ? (
      <aside className="note" role="dialog" aria-label="AI 便签">
        <header className="note__head">
          <strong>AI 便签</strong>
          <small>{user ? "账户会话" : "游客会话"}</small>
          <span className="spacer" />
          <button
            type="button"
            className="icon-btn"
            aria-label="新对话"
            onClick={() => {
              source.current?.close();
              setConversation(null);
              setMessages([]);
              setStage("");
            }}
          >
            <Icon name="plus" />
          </button>
          <button
            type="button"
            className="icon-btn"
            aria-label="关闭 AI 便签"
            onClick={() => update({ noteOpen: false })}
          >
            <Icon name="close" />
          </button>
        </header>

        <div className="note__body" ref={body}>
          {configured === false ? (
            <p className="notice notice--error">
              AI 模型尚未配置，普通作业不受影响。
            </p>
          ) : null}
          {error ? (
            <p className="notice notice--error" role="alert">
              {error}
            </p>
          ) : null}

          {messages.length === 0 ? (
            <div className="note__intro">
              <span className="eyebrow">READING COMPANION</span>
              <h3>{file ? "一起读这份文档" : "先放一份 PDF 到台面"}</h3>
              <p>
                {file
                  ? "可以直接提问，也可以从下面的问题开始。回答会带原文引用，点引用会跳到对应页。"
                  : "便签依附于台面上的文档；上纸之后就能就内容提问、要摘要或按章节梳理。"}
              </p>
              <div className="starters">
                {[
                  "用三句话概括这份文档",
                  "按章节梳理结构与重点",
                  "把关键数字列成一张表",
                ].map((prompt) => (
                  <button
                    key={prompt}
                    type="button"
                    disabled={!file || configured === false || busy}
                    onClick={() => void send(prompt)}
                  >
                    {prompt}
                  </button>
                ))}
              </div>
            </div>
          ) : null}

          {messages.map((message) =>
            message.role === "user" ? (
              <p className="msg msg--user" key={message.id}>
                {message.question || message.text}
              </p>
            ) : (
              <div className="msg msg--ai" key={message.id}>
                <b>
                  {message.mode === "WELCOME" ? "文档助手" : "AI 作答"}
                  {message.status === "RUNNING" ? " · 生成中" : ""}
                </b>
                {message.text
                  .split("\n")
                  .filter((line) => line.trim())
                  .map((line, index) =>
                    /^#{1,4}\s/.test(line) ? (
                      <p className="heading" key={index}>
                        {line.replace(/^#{1,4}\s+/, "")}
                      </p>
                    ) : (
                      <p key={index}>{line}</p>
                    ),
                  )}
                {message.citations?.length ? (
                  <p style={{ display: "flex", flexWrap: "wrap", gap: 4 }}>
                    {message.citations.map((citation) => (
                      <button
                        key={citation.id}
                        type="button"
                        className="cite"
                        aria-label={`跳到第 ${citation.page} 页原文`}
                        onClick={() =>
                          actions.locate({
                            page: citation.page,
                            bounds: citation.bounds ?? [],
                          })
                        }
                      >
                        第 {citation.page} 页
                      </button>
                    ))}
                  </p>
                ) : null}
                {message.status === "FAILED" ? (
                  <p className="notice notice--error">
                    {message.error || "生成失败"}
                  </p>
                ) : null}
              </div>
            ),
          )}

          {stage ? (
            <p className="mono" style={{ fontSize: 9.5, color: "var(--ink-3)" }}>
              {stage}
            </p>
          ) : null}
        </div>

        <div className="note__compose">
          <textarea
            value={question}
            aria-label="向当前文档提问"
            placeholder="直接提问，Enter 发送"
            maxLength={2000}
            onChange={(event) => setQuestion(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.shiftKey) {
                event.preventDefault();
                void send(question);
              }
            }}
          />
          {running ? (
            <button
              type="button"
              className="btn btn--sm"
              aria-label="停止生成"
              onClick={() => void stop()}
            >
              <Icon name="stop" />
            </button>
          ) : (
            <button
              type="button"
              className="btn btn--sm btn--ink"
              aria-label="发送提问"
              disabled={!file || configured === false || busy || !question.trim()}
              onClick={() => void send(question)}
            >
              <Icon name="arrow" />
            </button>
          )}
        </div>
        <div className="note__meta">
          <span>{conversation ? "会话已保存" : "基于当前文档"}</span>
          <span>Enter 发送 · Shift+Enter 换行</span>
        </div>
      </aside>
      ) : null}
    </>
  );
}