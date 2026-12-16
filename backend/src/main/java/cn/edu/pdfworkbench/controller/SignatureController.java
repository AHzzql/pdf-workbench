package cn.edu.pdfworkbench.controller;

import cn.edu.pdfworkbench.service.PdfService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 接收 PDF 数字签署、验签和移除签名请求，区分签署材料和验签信任证书。
 */
@RestController
@RequestMapping(value = "/api/v1/pdf/signatures", consumes = "multipart/form-data")
@Tag(name = "数字签名")
public class SignatureController {
  private final PdfService service;

  /**
   * 构造 SignatureController，保存该组件运行时使用的依赖或初始参数。
   *
   * @param service 处理此接口业务的服务对象
   */
  public SignatureController(PdfService service) {
    this.service = service;
  }

  /**
   * 接收并校验请求，使用 PKCS#12 证书签署 PDF。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param certificate 本次处理使用的证书
   * @param certificatePassword 解锁签名材料使用的口令，不是 PDF 的密码
   * @param alias 传入的 String 类型参数 alias
   * @param reason 传入的 String 类型参数 reason
   * @param location 传入的 String 类型参数 location
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/sign", produces = "application/pdf")
  @Operation(summary = "使用 PKCS#12 证书签署 PDF")
  public void sign(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestPart MultipartFile certificate,
      @RequestParam String certificatePassword,
      @RequestParam(required = false) String alias,
      @RequestParam(required = false) String reason,
      @RequestParam(required = false) String location,
      HttpServletResponse response)
      throws IOException {
    service.sign(
        file, password, certificate, certificatePassword, alias, reason, location, response);
  }

  /**
   * 用提供的文档密码打开 PDF，按可选信任证书核验签名并返回结果。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param trustCertificates 本次处理使用的信任证书
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/verify", produces = "application/json")
  @Operation(summary = "验证签名完整性、修订、有效期和证书信任")
  public void verify(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestPart(required = false) MultipartFile trustCertificates,
      HttpServletResponse response)
      throws IOException {
    // password 用于打开文档；trustCertificates 是验签时的信任依据，不是签署时使用的私钥。
    service.verify(file, password, trustCertificates, response);
  }

  /**
   * 接收并校验请求，移除全部签名。
   *
   * @param file 本次操作使用的文件
   * @param password 用于本次文档或账户校验的口令
   * @param confirmRemoval 是否启用「confirmRemoval」所对应的行为
   * @param response 当前 HTTP 响应，用于写回结果
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @PostMapping(value = "/remove", produces = "application/pdf")
  @Operation(summary = "移除全部签名", description = "仅支持未加密文档，保留普通表单及批注。")
  public void remove(
      @RequestPart MultipartFile file,
      @RequestParam(required = false) String password,
      @RequestParam boolean confirmRemoval,
      HttpServletResponse response)
      throws IOException {
    service.remove(file, password, confirmRemoval, response);
  }
}
