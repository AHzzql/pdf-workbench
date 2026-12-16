package cn.edu.pdfworkbench.ai;

/**
 * 保存阅读解析得到的页数、加密标记、章节和原文片段。
 */
public record ParsedReadingDocument(int pages, boolean encrypted, AiTypes.Content content) {}
