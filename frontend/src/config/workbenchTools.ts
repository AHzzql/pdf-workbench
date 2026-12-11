export const groups = [
  { id: "read", title: "阅读与批注" },
  { id: "pages", title: "页面管理" },
  { id: "convert", title: "格式转换" },
  { id: "extract", title: "内容提取" },
  { id: "protect", title: "文档保护" },
] as const;

type Tool = {
  id: string;
  group: (typeof groups)[number]["id"];
  title: string;
  hint: string;
  action: string;
  operation?: boolean;
};

export const tools = [
  {
    id: "text",
    group: "read",
    title: "阅读与搜索",
    hint: "阅读原页，提取文本或搜索关键词并定位到原文。",
    action: "提取文本",
  },
  {
    id: "annotate",
    group: "read",
    title: "添加批注",
    hint: "把文字便签写入指定页面，下载带批注的副本。",
    action: "添加批注",
    operation: true,
  },
  {
    id: "info",
    group: "read",
    title: "文档信息",
    hint: "查看元数据、书签与已有批注，跳转到对应原页。",
    action: "读取信息",
  },
  {
    id: "merge",
    group: "pages",
    title: "合并 PDF",
    hint: "排列多份 PDF 的输入顺序，合并为一份文件。",
    action: "合并 PDF",
    operation: true,
  },
  {
    id: "split",
    group: "pages",
    title: "拆分 PDF",
    hint: "将原文档拆成多个 PDF，打包下载。",
    action: "拆分 PDF",
    operation: true,
  },
  {
    id: "organize",
    group: "pages",
    title: "整理页面",
    hint: "按指定顺序保留页面，调整页序和方向。",
    action: "整理页面",
    operation: true,
  },
  {
    id: "pdf-to-images",
    group: "convert",
    title: "PDF 转图片",
    hint: "将 PDF 页面转成 PNG 或 JPEG 图片。",
    action: "导出图片",
    operation: true,
  },
  {
    id: "images-to-pdf",
    group: "convert",
    title: "图片转 PDF",
    hint: "按列表顺序将 PNG、JPEG 图片编排为 PDF。",
    action: "生成 PDF",
    operation: true,
  },
  {
    id: "word-to-pdf",
    group: "convert",
    title: "Word 转 PDF",
    hint: "将 Word DOCX 的页面、表格和图片排版导出为 PDF。",
    action: "转换为 PDF",
    operation: true,
  },
  {
    id: "pdf-to-word",
    group: "convert",
    title: "PDF 转 Word",
    hint: "将 PDF 转为 DOCX，重建可编辑的文字和表格，并保留图片。便签可在 Word 的「审阅」中查看；扫描页保留图像，不做 OCR。",
    action: "导出 Word",
    operation: true,
  },
  {
    id: "tables",
    group: "extract",
    title: "表格提取",
    hint: "识别规则网格表格并导出 CSV。",
    action: "解析表格",
  },
  {
    id: "images",
    group: "extract",
    title: "图片提取",
    hint: "导出 PDF 内嵌的图片资源及来源清单。",
    action: "提取图片",
  },
  {
    id: "encrypt",
    group: "protect",
    title: "文档加密",
    hint: "设置打开密码、所有者密码和访问权限。",
    action: "加密文档",
  },
  {
    id: "signatures",
    group: "protect",
    title: "数字签名",
    hint: "签署文档、验证数字签名或移除签名。",
    action: "验证签名",
  },
  {
    id: "watermark",
    group: "protect",
    title: "文档水印",
    hint: "在指定页面添加文字或图片标记。",
    action: "添加水印",
  },
] satisfies Tool[];
