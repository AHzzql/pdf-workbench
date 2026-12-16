package cn.edu.pdfworkbench.controller;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.service.PdfService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 提供文本、正则搜索、元数据、表格与嵌入图片提取接口。
 */
@RestController
@RequestMapping(value = "/api/v1/pdf", consumes = "multipart/form-data")
@Tag(name = "文档解析")
public class ExtractionController {
  private final PdfService service;

  /**
   * 构造 ExtractionController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   */
  public ExtractionController(PdfService service) {
    this.service = service;
  }

  /**
   * 接收并校验请求，分页提取文本、字体、颜色与坐标。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param preserveParagraphs 是否按段落保留原文结构
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/text", produces = "application/json")
  @Operation(summary = "分页提取文本、字体、颜色与坐标")
  public void text(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      @RequestParam(defaultValue = "true") boolean preserveParagraphs,
      HttpServletResponse response)
      throws IOException {
    service.text(file, password, new TextOptions(pages, preserveParagraphs), response);
  }

  /**
   * 接收并校验请求，正则搜索文本。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param pattern 将要匹配的正则表达式
   * @param flags 正则匹配选项的组合值
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/text/search", produces = "application/json")
  @Operation(summary = "正则搜索文本")
  public void search(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      @RequestParam String pattern,
      @RequestParam(defaultValue = "0") int flags,
      HttpServletResponse response)
      throws IOException {
    service.search(file, password, new SearchOptions(pages, pattern, flags), response);
  }

  /**
   * 接收并校验请求，读取元数据、书签及批注。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/info", produces = "application/json")
  @Operation(summary = "读取元数据、书签及批注")
  public void info(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      HttpServletResponse response)
      throws IOException {
    service.info(file, password, response);
  }

  /**
   * 接收并校验请求，解析规则网格表格。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/tables", produces = "application/json")
  @Operation(summary = "解析规则网格表格")
  public void tables(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      @RequestParam(required = false) Float x,
      @RequestParam(required = false) Float y,
      @RequestParam(required = false) Float width,
      @RequestParam(required = false) Float height,
      HttpServletResponse response)
      throws IOException {
    service.tables(
        file, password, new TableOptions(pages, region(x, y, width, height)), null, response);
  }

  /**
   * 接收并校验请求，导出指定表格 CSV。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param pages 待处理页面的选择范围
   * @param tableIndex 要导出的表格索引，从 0 开始
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/tables/csv", produces = "text/csv")
  @Operation(summary = "导出指定表格 CSV", description = "tableIndex 从 0 开始；公式前缀添加单引号。")
  public void csv(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(required = false) String pages,
      @RequestParam int tableIndex,
      @RequestParam(required = false) Float x,
      @RequestParam(required = false) Float y,
      @RequestParam(required = false) Float width,
      @RequestParam(required = false) Float height,
      HttpServletResponse response)
      throws IOException {
    service.tables(
        file, password, new TableOptions(pages, region(x, y, width, height)), tableIndex, response);
  }

  /**
   * 接收并校验请求，导出图片原始流、PNG/JPG 及来源清单。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param format 要求导出的文件格式
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/images", produces = "application/zip")
  @Operation(summary = "导出图片原始流、PNG/JPG 及来源清单")
  public void images(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(defaultValue = "PNG") ImageFormat format,
      HttpServletResponse response)
      throws IOException {
    service.images(file, password, format, response);
  }

  // 四项都省略表示整页；只填部分坐标无法确定选区，直接拒绝。
  /**
   * 将坐标与宽高转换为矩形；全部省略表示整页，只给部分参数则拒绝。
   *
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   * @return 处理得到的 Rect；没有可用结果时返回 null
   */
  private static Rect region(Float x, Float y, Float width, Float height) {
    if (x == null && y == null && width == null && height == null) return null;
    if (x == null || y == null || width == null || height == null)
      throw new IllegalArgumentException("区域参数不完整");
    return new Rect(x, y, width, height);
  }
}
