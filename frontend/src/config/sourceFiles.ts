export const maxSourceBytes = 50 * 1024 * 1024;
export const maxSourceFiles = 20;

const formats = {
  pdf: [/\.pdf$/i, "请选择 PDF 文件"],
  image: [/\.(png|jpe?g)$/i, "请选择 PNG 或 JPEG 图片"],
  word: [/\.docx$/i, "请选择 Word DOCX 文件"],
} as const;

export function sourceProblem(file: File, kind: keyof typeof formats = "pdf") {
  if (!file.size) return "文件为空";
  if (file.size > maxSourceBytes) return "文件不能超过 50 MiB";
  const [extension, message] = formats[kind];
  if (!extension.test(file.name)) return message;
  return "";
}

export function sourceBatchTooLarge(files: readonly File[]) {
  return files.reduce((total, file) => total + file.size, 0) > maxSourceBytes;
}
