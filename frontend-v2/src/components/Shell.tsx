import { jobById } from "../jobs";
import { actions, update, useWorkspace } from "../store";
import { Icon } from "./Icons";

function DocChip() {
  const { file, page } = useWorkspace();
  if (!file)
    return (
      <div className="doc-chip doc-chip--empty" title="尚未上纸">
        <b>PDF</b>
        <div>
          <strong>尚未选择文档</strong>
          <small>拖入或点击上纸</small>
        </div>
      </div>
    );
  return (
    <div className="doc-chip" title={file.name}>
      <b>PDF</b>
      <div>
        <strong>{file.name}</strong>
        <small>
          {(file.size / 1024 / 1024).toFixed(2)} MiB · 第 {page} 页
        </small>
      </div>
    </div>
  );
}

export function Masthead() {
  const { jobId, user, ticketOpen } = useWorkspace();
  const job = jobById(jobId);
  return (
    <header className="masthead">
      <div className="brand" aria-label="PRESS 文档印制">
        <strong>PRESS</strong>
        <span>DOCUMENT PRESS</span>
      </div>
      <div className="job-head">
        <span className="job-plate">JOB {job.plate}</span>
        <h1 className="job-title">{job.title}</h1>
        <span className="job-en">{job.en}</span>
      </div>
      <div className="mast-right">
        <DocChip />
        <button
          type="button"
          className="cmd-trigger"
          aria-label="打开命令台"
          onClick={() => update({ cmdOpen: true })}
        >
          <Icon name="command" />
          <span>命令</span>
          <kbd>⌘K</kbd>
        </button>
        <button
          type="button"
          className="account-btn"
          aria-label={user ? "账户设置" : "登录"}
          onClick={() => update({ accountOpen: true })}
        >
          <Icon name="user" />
          <span>{user?.displayName ?? "登录"}</span>
        </button>
        <button
          type="button"
          className="cmd-trigger ticket-toggle"
          aria-label={ticketOpen ? "收起工单" : "展开工单"}
          onClick={() => update({ ticketOpen: !ticketOpen })}
        >
          <Icon name="ticket" />
          <span>工单</span>
        </button>
      </div>
    </header>
  );
}

export function Dock() {
  const { jobId } = useWorkspace();
  return (
    <nav className="dock" aria-label="作业类型">
      <span className="dock__cap">JOBS</span>
      {[
        "text",
        "tables",
        "images",
        "encrypt",
        "signatures",
        "watermark",
        "info",
      ].map((id) => {
        const job = jobById(id);
        return (
          <button
            key={id}
            type="button"
            className="plate"
            aria-current={jobId === id ? "page" : undefined}
            title={`${job.plate} ${job.title}`}
            onClick={() => actions.selectJob(id)}
          >
            <b>{job.plate}</b>
            <Icon name={id} />
            <span>{job.title}</span>
          </button>
        );
      })}
      <div className="dock__foot">
        <small>
          v2.0
          <br />
          PRESS
        </small>
      </div>
    </nav>
  );
}