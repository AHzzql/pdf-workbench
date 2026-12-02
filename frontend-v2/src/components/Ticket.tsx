import { jobById, visibleFields } from "../jobs";
import { actions, useWorkspace } from "../store";
import { DocPassword, Fields, RunButton } from "./Fields";

export function Ticket() {
  const { jobId, mode, values, error, busy, file } = useWorkspace();
  const job = jobById(jobId);
  return (
    <aside className="ticket" aria-label="作业工单">
      <header className="ticket-head">
        <div className="ticket-head__row">
          <h2>JOB TICKET · {job.plate}</h2>
          <span className="stamp stamp--blue">{job.action}</span>
        </div>
        <p>{job.blurb}</p>
        {job.modes ? (
          <div className="segmented" role="group" aria-label="作业方式">
            {job.modes.map((item) => (
              <button
                key={item.value}
                type="button"
                aria-pressed={mode === item.value}
                onClick={() => actions.setMode(item.value)}
              >
                {item.label}
              </button>
            ))}
          </div>
        ) : null}
      </header>
      <div className="ticket-body">
        {error ? (
          <div className="alert" role="alert">
            {error}
          </div>
        ) : null}
        <DocPassword />
        <fieldset className="fieldset" disabled={busy}>
          <legend>参数 / SPEC</legend>
          <Fields fields={visibleFields(job, mode, values)} />
        </fieldset>
      </div>
      <footer className="ticket-foot">
        <RunButton />
        <div className="ticket-note">
          <span>{file ? "源文件保持不变" : "等待上纸"}</span>
          <span>⌘ ↵ 运行</span>
        </div>
      </footer>
    </aside>
  );
}