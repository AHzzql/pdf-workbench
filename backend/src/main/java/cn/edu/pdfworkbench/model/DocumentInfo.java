package cn.edu.pdfworkbench.model;

import java.util.List;
import java.util.Map;

/** 文档目录、元数据及批注，不持有底层 PDF 对象。 */
public record DocumentInfo(
    int pageCount,
    Map<String, String> standardMetadata,
    Map<String, String> customMetadata,
    String xmp,
    List<Bookmark> bookmarks,
    List<AnnotationData> annotations,
    List<String> diagnostics) {
  /**
   * 构造 DocumentInfo，保存该组件运行时使用的依赖或初始参数。
   *
   * @param pageCount 输入文档的总页数
   * @param standardMetadata 参与本次处理的standardMetadata集合
   * @param customMetadata 参与本次处理的customMetadata集合
   * @param xmp 传入的 String 类型参数 xmp
   * @param bookmarks 参与本次处理的bookmarks集合
   * @param annotations 参与本次处理的annotations集合
   * @param diagnostics 参与本次处理的diagnostics集合
   */
  public DocumentInfo {
    standardMetadata = Map.copyOf(standardMetadata);
    customMetadata = Map.copyOf(customMetadata);
    bookmarks = List.copyOf(bookmarks);
    annotations = List.copyOf(annotations);
    diagnostics = List.copyOf(diagnostics);
  }

  /**
   * 承载 Bookmark 的结构化数据，字段由构造参数定义。
   */
  public record Bookmark(String title, Integer page, String externalUri, List<Bookmark> children) {
    /**
     * 构造 Bookmark，保存该组件运行时使用的依赖或初始参数。
     *
     * @param title 传入的 String 类型参数 title
     * @param page 要处理的页面或页码
     * @param externalUri 本次处理使用的externalURI
     * @param children 参与本次处理的children集合
     */
    public Bookmark {
      children = List.copyOf(children);
    }
  }

  /**
   * 承载 AnnotationData 的结构化数据，字段由构造参数定义。
   */
  public record AnnotationData(
      int page, String type, String author, String contents, Rect bounds, List<Float> quadPoints) {
    /**
     * 构造 AnnotationData，保存该组件运行时使用的依赖或初始参数。
     *
     * @param page 要处理的页面或页码
     * @param type 传入的 String 类型参数 type
     * @param author 传入的 String 类型参数 author
     * @param contents 传入的 String 类型参数 contents
     * @param bounds 已计算的几何边界
     * @param quadPoints 参与本次处理的quadPoints集合
     */
    public AnnotationData {
      quadPoints = List.copyOf(quadPoints);
    }
  }
}
