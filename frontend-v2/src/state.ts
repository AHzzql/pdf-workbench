import type { FieldValue } from "./lib/api";
import type { JobDef } from "./jobs";
import type { Selection } from "./types";

export type Value = string | number | boolean | File | null;

export interface Workspace {
  jobId: string;
  mode: string;
  values: Record<string, Value>;
  file: File | null;
  password: string;
  busy: boolean;
  error: string;
  result: unknown;
  completed: boolean;
  download: { url: string; name: string; note?: string } | null;
  page: number;
  selection: Selection | null;
  total: number;
  pageWidth: number;
  zoom: number | "fit";
  stageHeight: number;
  cmdOpen: boolean;
  accountOpen: boolean;
  noteOpen: boolean;
  ticketOpen: boolean;
  user: { id: string; email: string; displayName: string } | null;
  workspaceId: string;
  accountOffline: boolean;
  toast: string;
}

const initialValues: Record<string, Value> = {
  pages: "",
  preserveParagraphs: true,
  pattern: "",
  flags: 0,
  format: "PNG",
  userPassword: "",
  ownerPassword: "",
  keyLength: 256,
  allowPrint: true,
  allowCopy: true,
  allowModify: true,
  certificatePassword: "",
  certificate: null,
  trustCertificates: null,
  alias: "",
  reason: "",
  location: "",
  confirmRemoval: false,
  type: "TEXT",
  text: "",
  image: null,
  x: 60,
  y: 60,
  fontSize: 28,
  color: "#1b3fe0",
  width: 160,
  height: 100,
  angle: 30,
  opacity: 0.3,
};

export const initialState: Workspace = {
  jobId: "text",
  mode: "extract",
  values: { ...initialValues },
  file: null,
  password: "",
  busy: false,
  error: "",
  result: null,
  completed: false,
  download: null,
  page: 1,
  selection: null,
  total: 0,
  pageWidth: 0,
  zoom: "fit",
  stageHeight: 55,
  cmdOpen: false,
  accountOpen: false,
  noteOpen: false,
  ticketOpen: false,
  user: null,
  workspaceId: "",
  accountOffline: false,
  toast: "",
};

export function defaultsFor(job: JobDef): Record<string, Value> {
  const values: Record<string, Value> = { ...initialValues };
  if (job.modes) values.mode = job.modes[0].value;
  return values;
}

export function buildFields(job: JobDef, values: Record<string, Value>) {
  const fields: Record<string, FieldValue> = {};
  for (const [name, value] of Object.entries(values)) {
    if (name === "mode" || name === "color") continue;
    fields[name] = value as FieldValue;
  }
  if (job.id === "watermark" && typeof values.color === "string") {
    fields.rgb = parseInt(String(values.color).slice(1), 16);
  }
  return job.build(fields, values);
}