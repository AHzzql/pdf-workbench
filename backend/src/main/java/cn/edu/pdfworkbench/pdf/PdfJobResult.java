package cn.edu.pdfworkbench.pdf;

import cn.edu.pdfworkbench.util.WordConversionUtils;
import java.util.Map;

public record PdfJobResult(String contentType, String downloadName, Map<String, String> headers,
    String errorKind, int status, String code, String message) {
  // 生成和校验使用同一份白名单，拒绝未知文件名以及与文件名不符的响应类型。
  static String mediaType(String name) {
    return switch (name) {
      case null -> "application/json;charset=UTF-8";
      case "table.csv" -> "text/csv;charset=UTF-8";
      case "images.zip", "split.zip", "pages.zip" -> "application/zip";
      case "pdf-converted.docx" -> WordConversionUtils.DOCX_MIME;
      case "encrypted.pdf", "signed.pdf", "unsigned.pdf", "watermarked.pdf", "annotated.pdf",
          "merged.pdf", "organized.pdf", "converted.pdf", "word-converted.pdf" -> "application/pdf";
      default -> null;
    };
  }
}
