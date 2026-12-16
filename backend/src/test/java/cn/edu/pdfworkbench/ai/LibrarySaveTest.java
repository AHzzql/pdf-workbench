package cn.edu.pdfworkbench.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.edu.pdfworkbench.ai.AiRepository.LibraryFile;
import cn.edu.pdfworkbench.ai.AiTypes.LibraryPdf;
import cn.edu.pdfworkbench.exception.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

/**
 * 覆盖 LibrarySave 的预期行为、边界与失败分支。
 */
class LibrarySaveTest {
  private final AiRepository repository = mock(AiRepository.class);
  private final AiDocuments documents = new AiDocuments(repository, null, null, null, null, null);
  private final byte[] bytes = "%PDF-demo".getBytes(StandardCharsets.US_ASCII);
  private final LibraryPdf entry = new LibraryPdf("saved", "a.pdf", bytes.length, 1);

  /**
   * saved，供相关断言复用。
   *
   * @return 本次操作得到的 LibraryFile
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private LibraryFile saved() throws Exception {
    var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    return new LibraryFile(entry, hash);
  }

  /**
   * save，供相关断言复用。
   *
   * @param name 传入的 String 类型参数 name
   * @param content 解析、检索或存储所用的文档内容
   * @return 本次操作得到的 LibraryPdf
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  private LibraryPdf save(String name, byte[] content) throws Exception {
    return documents.saveToLibrary(new MockMultipartFile("file", name, "application/pdf", content));
  }

  /**
   * 验证「重试ReusesMatching文件EvenAtCapacity」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void retryReusesMatchingFileEvenAtCapacity() throws Exception {
    when(repository.libraryFiles()).thenReturn(Collections.nCopies(20, saved()));
    assertEquals(entry, save("a.pdf", bytes));
    var error = assertThrows(ApiException.class, () -> save("b.pdf", bytes));
    assertEquals("LIBRARY_FULL", error.code());
    verify(repository, never()).publishDocument(any(), any(), any());
  }

  /**
   * 验证「different内容或Name保留SeparateRecords」场景的行为与断言。
   *
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  @Test
  void differentContentOrNameKeepsSeparateRecords() throws Exception {
    when(repository.libraryFiles()).thenReturn(List.of(saved()));
    assertNotEquals(entry.id(), save("a.pdf", "%PDF-edit".getBytes(StandardCharsets.US_ASCII)).id());
    assertNotEquals(entry.id(), save("b.pdf", bytes).id());
    verify(repository, times(2)).publishDocument(any(), any(), any());
  }
}
