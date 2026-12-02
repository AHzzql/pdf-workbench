import type { FieldValue } from "./lib/api";

export type Mode = { value: string; label: string };

export type FieldSpec =
  | {
      kind: "text";
      name: string;
      label: string;
      placeholder?: string;
      hint?: string;
      optional?: boolean;
    }
  | {
      kind: "number";
      name: string;
      label: string;
      min?: number;
      max?: number;
      step?: number;
      hint?: string;
    }
  | {
      kind: "select";
      name: string;
      label: string;
      options: { value: string; label: string }[];
      hint?: string;
    }
  | { kind: "check"; name: string; label: string; hint?: string }
  | { kind: "password"; name: string; label: string; hint?: string; optional?: boolean }
  | { kind: "file"; name: string; label: string; accept: string; hint?: string }
  | { kind: "color"; name: string; label: string }
  | { kind: "note"; text: string }
  | { kind: "group"; label: string; fields: FieldSpec[] };

export type ProofKind =
  | "text"
  | "search"
  | "tables"
  | "delivery"
  | "signatures"
  | "info";

export interface JobDef {
  id: string;
  plate: string;
  title: string;
  en: string;
  blurb: string;
  action: string;
  proof: ProofKind;
  modes?: Mode[];
  fields: () => FieldSpec[];
  build: (
    fields: Record<string, FieldValue>,
    values: Record<string, unknown>,
  ) => { endpoint: string; fields: Record<string, FieldValue> };
}

export function nameOf(field: FieldSpec): string {
  return "name" in field ? field.name : "";
}

const pages: FieldSpec = {
  kind: "text",
  name: "pages",
  label: "页码范围",
  placeholder: "全部页，例如 1,3-5",
  optional: true,
};

export const JOBS: JobDef[] = [
  {
    id: "text",
    plate: "01",
    title: "文本提取",
    en: "Text Extraction",
    blurb: "把页面里的文字、字号与位置取出来，保留段落结构。",
    action: "提取文本",
    proof: "text",
    modes: [
      { value: "extract", label: "提取" },
      { value: "search", label: "正则检索" },
    ],
    fields: () => [
      pages,
      { kind: "check", name: "preserveParagraphs", label: "按段落合并" },
      { kind: "text", name: "pattern", label: "正则表达式", placeholder: "例如 发票号[:：]\\s*\\d+" },
      {
        kind: "select",
        name: "flags",
        label: "匹配方式",
        options: [
          { value: "0", label: "区分大小写" },
          { value: "1", label: "忽略大小写" },
          { value: "4", label: "多行匹配" },
          { value: "2", label: "点匹配换行" },
        ],
      },
      { kind: "note", text: "检索结果可点选定位到原文位置。" },
    ],
    build: (fields, values) =>
      values.mode === "search"
        ? { endpoint: "text/search", fields }
        : { endpoint: "text", fields },
  },
  {
    id: "tables",
    plate: "02",
    title: "表格提取",
    en: "Table Scan",
    blurb: "识别由横竖线构成的规则表格，逐格导出或转成 CSV。",
    action: "解析表格",
    proof: "tables",
    fields: () => [
      pages,
      { kind: "note", text: "只识别规则网格；扫描件与斜线表格不在范围内。" },
    ],
    build: (fields) => ({ endpoint: "tables", fields }),
  },
  {
    id: "images",
    plate: "03",
    title: "图片提取",
    en: "Image Pull",
    blurb: "导出页面中的位图资源，附带原始流与来源清单。",
    action: "提取图片",
    proof: "delivery",
    fields: () => [
      {
        kind: "select",
        name: "format",
        label: "转换格式",
        options: [
          { value: "PNG", label: "PNG · 无损" },
          { value: "JPG", label: "JPG · 更小" },
        ],
        hint: "ZIP 内含原始流、转换图与清单。",
      },
    ],
    build: (fields) => ({ endpoint: "images", fields }),
  },
  {
    id: "encrypt",
    plate: "04",
    title: "文档加密",
    en: "Seal & Lock",
    blurb: "设置打开密码与权限位，输出加密副本。",
    action: "加密文档",
    proof: "delivery",
    fields: () => [
      { kind: "password", name: "userPassword", label: "打开密码", optional: true },
      { kind: "password", name: "ownerPassword", label: "所有者密码" },
      {
        kind: "select",
        name: "keyLength",
        label: "加密强度",
        options: [
          { value: "256", label: "AES-256" },
          { value: "128", label: "AES-128" },
        ],
      },
      {
        kind: "group",
        label: "权限",
        fields: [
          { kind: "check", name: "allowPrint", label: "允许打印" },
          { kind: "check", name: "allowCopy", label: "允许复制内容" },
          { kind: "check", name: "allowModify", label: "允许修改" },
        ],
      },
    ],
    build: (fields) => ({ endpoint: "encrypt", fields }),
  },
  {
    id: "signatures",
    plate: "05",
    title: "数字签名",
    en: "Signature Desk",
    blurb: "验证既有签名、用 PKCS#12 签署，或生成移除签名的副本。",
    action: "验证签名",
    proof: "signatures",
    modes: [
      { value: "verify", label: "验证" },
      { value: "sign", label: "签署" },
      { value: "remove", label: "移除" },
    ],
    fields: () => [
      { kind: "file", name: "certificate", label: "签名证书 PKCS#12", accept: ".p12,.pfx" },
      { kind: "password", name: "certificatePassword", label: "证书密码" },
      { kind: "text", name: "alias", label: "证书别名", optional: true },
      { kind: "text", name: "reason", label: "签署原因", optional: true },
      { kind: "text", name: "location", label: "签署地点", optional: true },
      {
        kind: "file",
        name: "trustCertificates",
        label: "信任证书",
        accept: ".cer,.crt,.pem",
        hint: "不提供时不判定可信，也不做在线吊销检查。",
      },
      {
        kind: "check",
        name: "confirmRemoval",
        label: "确认移除副本中的全部签名",
        hint: "移除会改变文档，影响真实性与完整性验证。",
      },
    ],
    build: (fields, values) => ({
      endpoint: `signatures/${String(values.mode ?? "verify")}`,
      fields,
    }),
  },
  {
    id: "watermark",
    plate: "06",
    title: "文档水印",
    en: "Overprint",
    blurb: "把文字或图片印到每一页，控制位置、角度与墨色浓度。",
    action: "添加水印",
    proof: "delivery",
    fields: () => [
      {
        kind: "select",
        name: "type",
        label: "水印类型",
        options: [
          { value: "TEXT", label: "文字" },
          { value: "IMAGE", label: "图片" },
        ],
      },
      { kind: "text", name: "text", label: "水印文字", placeholder: "内部资料 · 禁止外传" },
      { kind: "file", name: "image", label: "水印图片", accept: "image/png,image/jpeg" },
      { kind: "number", name: "fontSize", label: "字号", min: 1, max: 500 },
      { kind: "color", name: "color", label: "墨色" },
      { kind: "number", name: "width", label: "最大宽度", min: 1, max: 10000 },
      { kind: "number", name: "height", label: "最大高度", min: 1, max: 10000 },
      { kind: "number", name: "x", label: "位置 X" },
      { kind: "number", name: "y", label: "位置 Y" },
      { kind: "number", name: "angle", label: "角度", min: -360, max: 360 },
      { kind: "number", name: "opacity", label: "不透明度", min: 0, max: 1, step: 0.05 },
      { kind: "note", text: "坐标采用 PDF 原始坐标系，通常以左下角为原点。" },
    ],
    build: (fields) => ({ endpoint: "watermark", fields }),
  },
  {
    id: "info",
    plate: "07",
    title: "文档信息",
    en: "Colophon",
    blurb: "读取元数据、书签、批注与 XMP，作为后续处理依据。",
    action: "读取信息",
    proof: "info",
    fields: () => [
      { kind: "note", text: "读取整份文档：标准与自定义元数据、书签树、批注位置、XMP 与诊断信息。" },
    ],
    build: (fields) => ({ endpoint: "info", fields }),
  },
];

export function jobById(id: string): JobDef {
  return JOBS.find((job) => job.id === id) ?? JOBS[0]!;
}

export function modeOf(job: JobDef, mode: string): Mode {
  return job.modes?.find((item) => item.value === mode) ?? { value: mode, label: mode };
}

/** 按当前模式与取值过滤工单字段。 */
export function visibleFields(
  job: JobDef,
  mode: string,
  values: Record<string, unknown>,
): FieldSpec[] {
  const all = job.fields();
  if (job.id === "text") {
    if (mode === "search")
      return all.filter((field) =>
        ["pages", "pattern", "flags", "note"].includes(nameOf(field)),
      );
    return all.filter((field) =>
      ["pages", "preserveParagraphs"].includes(nameOf(field)),
    );
  }
  if (job.id === "signatures") {
    if (mode === "sign")
      return all.filter(
        (field) =>
          !["trustCertificates", "confirmRemoval"].includes(nameOf(field)),
      );
    if (mode === "verify")
      return all.filter((field) => nameOf(field) === "trustCertificates");
    return all.filter((field) => nameOf(field) === "confirmRemoval");
  }
  if (job.id === "watermark") {
    const text = values.type !== "IMAGE";
    return all.filter((field) => {
      const name = nameOf(field);
      if (name === "image") return !text;
      if (name === "text" || name === "fontSize" || name === "color") return text;
      if (name === "width" || name === "height") return !text;
      return true;
    });
  }
  return all;
}