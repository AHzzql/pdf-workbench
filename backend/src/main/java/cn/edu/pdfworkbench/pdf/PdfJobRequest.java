package cn.edu.pdfworkbench.pdf;
import com.fasterxml.jackson.databind.JsonNode;
public record PdfJobRequest(String operation,String password,JsonNode options,int maxPages,long maxOutput) {
  static final int MAX_BYTES = 65536;
  @Override public String toString() { return "PdfJobRequest[operation="+operation+", parameters=REDACTED]"; }
}
