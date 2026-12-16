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

class LibrarySaveTest {
  private final AiRepository repository = mock(AiRepository.class);
  private final AiDocuments documents = new AiDocuments(repository, null, null, null, null, null);
  private final byte[] bytes = "%PDF-demo".getBytes(StandardCharsets.US_ASCII);
  private final LibraryPdf entry = new LibraryPdf("saved", "a.pdf", bytes.length, 1);

  private LibraryFile saved() throws Exception {
    var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    return new LibraryFile(entry, hash);
  }

  private LibraryPdf save(String name, byte[] content) throws Exception {
    return documents.saveToLibrary(new MockMultipartFile("file", name, "application/pdf", content));
  }

  @Test
  void retryReusesMatchingFileEvenAtCapacity() throws Exception {
    when(repository.libraryFiles()).thenReturn(Collections.nCopies(20, saved()));
    assertEquals(entry, save("a.pdf", bytes));
    var error = assertThrows(ApiException.class, () -> save("b.pdf", bytes));
    assertEquals("LIBRARY_FULL", error.code());
    verify(repository, never()).publishDocument(any(), any(), any());
  }

  @Test
  void differentContentOrNameKeepsSeparateRecords() throws Exception {
    when(repository.libraryFiles()).thenReturn(List.of(saved()));
    assertNotEquals(entry.id(), save("a.pdf", "%PDF-edit".getBytes(StandardCharsets.US_ASCII)).id());
    assertNotEquals(entry.id(), save("b.pdf", bytes).id());
    verify(repository, times(2)).publishDocument(any(), any(), any());
  }
}
