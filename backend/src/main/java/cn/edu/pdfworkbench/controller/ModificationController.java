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
 * 为文档保护和水印请求组装输入参数，区分原文凭据和新文档保护设置。
 */
@RestController
@RequestMapping(
    value = "/api/v1/pdf",
    consumes = "multipart/form-data",
    produces = "application/pdf")
@Tag(name = "文档修改")
public class ModificationController {
  /**
   * 列出 水印Type 的有限取值，供相关流程按类型选择。
   */
  public enum WatermarkType {
    TEXT,
    IMAGE
  }

  private final PdfService service;

  /**
   * 构造 ModificationController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   */
  public ModificationController(PdfService service) {
    this.service = service;
  }

  /**
   * 打开原 PDF 后按新密码、加密强度及权限生成加密副本。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param userPassword 本次处理使用的user密码
   * @param ownerPassword 本次处理使用的归属方密码
   * @param keyLength 本次处理使用的键长度
   * @param allowPrint 是否启用「allowPrint」所对应的行为
   * @param allowCopy 是否启用「allowCopy」所对应的行为
   * @param allowModify 是否启用「allowModify」所对应的行为
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping("/encrypt")
  @Operation(summary = "AES 加密及权限设置")
  public void encrypt(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam(defaultValue = "") String userPassword,
      @RequestParam String ownerPassword,
      @RequestParam(defaultValue = "256") int keyLength,
      @RequestParam(defaultValue = "true") boolean allowPrint,
      @RequestParam(defaultValue = "true") boolean allowCopy,
      @RequestParam(defaultValue = "true") boolean allowModify,
      HttpServletResponse response)
      throws IOException {
    // password 用于打开原文档；userPassword 和 ownerPassword 控制新文档的打开与权限管理。
    service.encrypt(
        file,
        password,
        new EncryptionOptions(
            userPassword, ownerPassword, keyLength, allowPrint, allowCopy, allowModify),
        response);
  }

  /**
   * 按所选种类组织文字或图片水印参数，位置以 PDF 默认用户空间解释。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param type 传入的 WatermarkType 类型参数 type
   * @param pages 待处理页面的选择范围
   * @param text 本次处理的文本
   * @param image 用于绘制、处理或导出的图片资源
   * @param x 区域或图形在页面坐标系中的横坐标
   * @param y 区域或图形在页面坐标系中的纵坐标
   * @param fontSize 本次处理使用的字体大小
   * @param rgb 传入的 int 类型参数 rgb
   * @param width 区域或输出宽度
   * @param height 区域或输出高度
   * @param angle 本次绘制或页面操作使用的角度
   * @param opacity 传入的 float 类型参数 opacity
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping("/watermark")
  @Operation(summary = "添加文字或图片水印", description = "位置采用 PDF 默认用户空间；角度为逆时针度数。")
  public void watermark(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam WatermarkType type,
      @RequestParam(required = false) String pages,
      @RequestParam(required = false) String text,
      @RequestPart(required = false) MultipartFile image,
      @RequestParam(defaultValue = "60") float x,
      @RequestParam(defaultValue = "60") float y,
      @RequestParam(defaultValue = "28") float fontSize,
      @RequestParam(defaultValue = "3355443") int rgb,
      @RequestParam(defaultValue = "160") float width,
      @RequestParam(defaultValue = "100") float height,
      @RequestParam(defaultValue = "30") float angle,
      @RequestParam(defaultValue = "0.3") float opacity,
      HttpServletResponse response)
      throws IOException {
    service.watermark(
        file,
        password,
        type == WatermarkType.TEXT
            ? new TextWatermark(pages, text, x, y, fontSize, rgb, angle, opacity)
            : null,
        new ImageWatermark(pages, null, x, y, width, height, angle, opacity),
        image,
        response);
  }
}
