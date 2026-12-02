export const maxSourceBytes = 50 * 1024 * 1024;
export const maxSourceFiles = 20;

export function sourceProblem(file: File, image = false) {
  if (!file.size) return "文件为空";
  if (file.size > maxSourceBytes) return "文件不能超过 50 MiB";
  if (image ? !/\.(png|jpe?g)$/i.test(file.name) : !/\.pdf$/i.test(file.name))
    return image ? "请选择 PNG 或 JPEG 图片" : "请选择 PDF 文件";
  return "";
}

export function sourceBatchTooLarge(files: readonly File[]) {
  return files.reduce((total, file) => total + file.size, 0) > maxSourceBytes;
}
