package cn.edu.pdfworkbench.pdf;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 承载 PDFJob请求 的结构化数据，字段由构造参数定义。
 */
public record PdfJobRequest(
        String operation, String password, JsonNode options, int maxPages, long maxOutput) {
    static final int MAX_BYTES = 65536;

    /**
     * 生成便于日志或调试阅读的文本表示。
     *
     * @return 本次操作得到的 String
     */
    @Override
    public String toString() {
        return "PdfJobRequest[operation=" + operation + ", parameters=REDACTED]";
    }
}
