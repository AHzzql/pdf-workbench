import { useState } from "react";
import { jobById, nameOf, type FieldSpec } from "../jobs";
import { actions, update, useWorkspace } from "../store";
import { Icon } from "./Icons";

function PasswordField({
  name,
  label,
  optional,
}: {
  name: string;
  label: string;
  optional?: boolean;
}) {
  const { values } = useWorkspace();
  const [visible, setVisible] = useState(false);
  return (
    <label className="field">
      <span className="field__label">
        {label}
        {optional ? <em>可选</em> : null}
      </span>
      <span className="pw">
        <input
          type={visible ? "text" : "password"}
          value={String(values[name] ?? "")}
          autoComplete="new-password"
          onChange={(event) => actions.setValue(name, event.target.value)}
        />
        <button
          type="button"
          onClick={() => setVisible((value) => !value)}
          aria-label={visible ? `隐藏${label}` : `显示${label}`}
        >
          {visible ? "隐藏" : "显示"}
        </button>
      </span>
    </label>
  );
}

function FileField({
  name,
  label,
  accept,
  hint,
}: {
  name: string;
  label: string;
  accept: string;
  hint?: string;
}) {
  const { values } = useWorkspace();
  const file = values[name] instanceof File ? (values[name] as File) : null;
  return (
    <label className="field">
      <span className="field__label">{label}</span>
      <span className="file-slot">
        <b>选择</b>
        <span>{file?.name ?? "未选择文件"}</span>
        <input
          type="file"
          accept={accept}
          aria-label={label}
          onChange={(event) =>
            actions.setValue(name, event.target.files?.[0] ?? null)
          }
        />
      </span>
      {hint ? <span className="field__hint">{hint}</span> : null}
    </label>
  );
}

export function Field({ spec }: { spec: FieldSpec }) {
  const { values } = useWorkspace();
  const name = nameOf(spec);
  const value = values[name];

  switch (spec.kind) {
    case "note":
      return <p className="field-note">{spec.text}</p>;

    case "group":
      return (
        <div className="fieldset" role="group" aria-label={spec.label}>
          <span className="field__label">{spec.label}</span>
          {spec.fields.map((field) => (
            <Field key={nameOf(field)} spec={field} />
          ))}
        </div>
      );

    case "check":
      return (
        <label className="check">
          <input
            type="checkbox"
            checked={Boolean(value)}
            onChange={(event) =>
              actions.setValue(name, event.target.checked)
            }
          />
          <span>
            {spec.label}
            {spec.hint ? <span className="field__hint">{spec.hint}</span> : null}
          </span>
        </label>
      );

    case "password":
      return (
        <PasswordField
          name={name}
          label={spec.label}
          optional={spec.optional}
        />
      );

    case "file":
      return (
        <FileField
          name={name}
          label={spec.label}
          accept={spec.accept}
          hint={spec.hint}
        />
      );

    case "select":
      return (
        <label className="field">
          <span className="field__label">{spec.label}</span>
          <select
            className="select"
            value={String(value ?? "")}
            onChange={(event) =>
              actions.setValue(
                name,
                spec.name === "flags" || spec.name === "keyLength"
                  ? Number(event.target.value)
                  : event.target.value,
              )
            }
          >
            {spec.options.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
          {spec.hint ? <span className="field__hint">{spec.hint}</span> : null}
        </label>
      );

    case "number":
      return (
        <label className="field">
          <span className="field__label">{spec.label}</span>
          <input
            className="input"
            type="number"
            min={spec.min}
            max={spec.max}
            step={spec.step}
            value={String(value ?? 0)}
            onChange={(event) =>
              actions.setValue(
                name,
                event.target.value === "" ? 0 : Number(event.target.value),
              )
            }
          />
          {spec.hint ? <span className="field__hint">{spec.hint}</span> : null}
        </label>
      );

    case "color":
      return (
        <label className="field">
          <span className="field__label">{spec.label}</span>
          <input
            className="input"
            type="color"
            value={String(value ?? "#1b3fe0")}
            onChange={(event) => actions.setValue(name, event.target.value)}
          />
        </label>
      );

    default:
      return (
        <label className="field">
          <span className="field__label">
            {spec.label}
            {spec.optional ? <em>可选</em> : null}
          </span>
          <input
            className="input"
            type="text"
            placeholder={spec.placeholder}
            value={String(value ?? "")}
            onChange={(event) => actions.setValue(name, event.target.value)}
          />
          {spec.hint ? <span className="field__hint">{spec.hint}</span> : null}
        </label>
      );
  }
}

export function Fields({ fields }: { fields: FieldSpec[] }) {
  return (
    <>
      {fields.map((field, index) =>
        field.kind === "group" ? (
          <Field key={field.label} spec={field} />
        ) : (
          <Field key={nameOf(field) || `note-${index}`} spec={field} />
        ),
      )}
    </>
  );
}

export function DocPassword() {
  const { password, file } = useWorkspace();
  const [draft, setDraft] = useState(password);
  function apply() {
    update({ password: draft });
  }
  return (
    <label className="field">
      <span className="field__label">
        文档打开密码<em>加密文档才需要</em>
      </span>
      <span className="pw">
        <input
          type="password"
          value={draft}
          autoComplete="off"
          placeholder="输入后点确认"
          onChange={(event) => setDraft(event.target.value)}
          onKeyDown={(event) => {
            if (event.key !== "Enter") return;
            event.preventDefault();
            apply();
          }}
        />
        <button
          type="button"
          disabled={!file || draft === password}
          onClick={apply}
        >
          确认
        </button>
      </span>
    </label>
  );
}

export function RunButton() {
  const { busy, file, jobId } = useWorkspace();
  const job = jobById(jobId);
  return (
    <button
      type="button"
      className={`btn run-btn${busy ? " btn--running" : ""}`}
      disabled={!file || busy}
      onClick={() => void actions.run()}
      aria-label={busy ? "正在处理" : job.action}
    >
      <span>{busy ? "处理中…" : job.action}</span>
      <Icon name={busy ? "stop" : "arrow"} />
    </button>
  );
}
