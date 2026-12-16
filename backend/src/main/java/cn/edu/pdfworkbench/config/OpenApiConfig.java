package cn.edu.pdfworkbench.config;

import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.util.WordConversionUtils;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.util.List;
import java.util.Locale;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 封装 打开API配置 的状态与操作，供所属模块复用。
 */
@Configuration
public class OpenApiConfig {
  private static final List<String> PDF_ERRORS =
      List.of("400", "403", "404", "413", "415", "422", "429", "500", "503", "504");
  private static final List<String> ACCOUNT_AND_AI_ERRORS =
      List.of("400", "401", "403", "404", "409", "413", "415", "422", "429", "500", "502", "503");

  /**
   * 计算或读取API，供本类的调用方使用。
   *
   * @return 本次操作得到的 OpenAPI
   */
  @Bean
  OpenAPI api() {
    return new OpenAPI().openapi("3.0.3").info(new Info().title("PDF 文档处理接口").version("1.1.0"));
  }

  /**
   * 计算或读取错误，供本类的调用方使用。
   *
   * @return 本次操作得到的 OpenApiCustomizer
   */
  @Bean
  OpenApiCustomizer errors() {
    return api ->
        api.getPaths()
            .forEach((url, path) -> {
              boolean accountOrAi =
                  url.startsWith("/api/v1/pdf/ai/") || url.startsWith("/api/v1/account/");
              if (!accountOrAi && !url.startsWith("/api/v1/pdf/")) return;
              for (var operation : path.readOperations()) {
                var responses = operation.getResponses();
                var ok = responses.get("200");
                var error =
                    new ObjectSchema()
                        .addProperty("status", new IntegerSchema())
                        .addProperty("code", new StringSchema())
                        .addProperty("message", new StringSchema());
                for (var code : accountOrAi ? ACCOUNT_AND_AI_ERRORS : PDF_ERRORS)
                  responses.addApiResponse(
                      code,
                      new ApiResponse()
                          .description(accountOrAi ? "请求失败，详细原因见 code 与 message" : "请求失败")
                          .content(content("application/json", error)));
                if (!accountOrAi) {
                  multipart(operation);
                  pdfResponse(api, url, ok);
                } else if (url.endsWith("/file")) {
                  ok.setContent(content("application/pdf", new StringSchema().format("binary")));
                }
              }
            });
  }

  /**
   * 计算或读取内容，供本类的调用方使用。
   *
   * @param mime 待写给调用方的媒体类型
   * @param schema 传入的 Schema&lt;?&gt; 类型参数 schema
   * @return 本次操作得到的 Content
   */
  private static Content content(String mime, Schema<?> schema) {
    return new Content().addMediaType(mime, new MediaType().schema(schema));
  }

  // 表单参数与文件属于同一个请求体，密码字段不向接口文档输出默认值或示例。
  /**
   * 处理 打开API配置 中的 multipart 操作。
   *
   * @param operation 传入的 Operation 类型参数 operation
   */
  private static void multipart(Operation operation) {
    Schema<?> body = operation.getRequestBody().getContent().get("multipart/form-data").getSchema();
    if (operation.getParameters() != null) {
      for (var parameter : operation.getParameters()) {
        body.addProperty(parameter.getName(), parameter.getSchema());
        if (Boolean.TRUE.equals(parameter.getRequired())) body.addRequiredItem(parameter.getName());
      }
      operation.setParameters(null);
    }
    if (body.getProperties() != null)
      body.getProperties()
          .forEach((name, field) -> {
            if (!name.toLowerCase(Locale.ROOT).contains("password")) return;
            field.setWriteOnly(true);
            field.setFormat("password");
            field.setExample(null);
            field.setDefault(null);
            field.setDefaultSetFlag(false);
            field.setExampleSetFlag(false);
          });
  }

  /**
   * PDF响应。
   *
   * @param api 本次处理使用的API
   * @param url 本次处理使用的URL
   * @param ok 传入的 ApiResponse 类型参数 ok
   */
  private static void pdfResponse(OpenAPI api, String url, ApiResponse ok) {
    Class<?> model =
        switch (url) {
          case "/api/v1/pdf/text" -> TextResult.class;
          case "/api/v1/pdf/text/search" -> SearchMatch.class;
          case "/api/v1/pdf/info" -> DocumentInfo.class;
          case "/api/v1/pdf/tables" -> TableData.class;
          case "/api/v1/pdf/signatures/verify" -> SignatureResult.class;
          default -> null;
        };
    if (model != null) {
      var resolved =
          ModelConverters.getInstance().resolveAsResolvedSchema(new AnnotatedType(model));
      resolved.referencedSchemas.forEach((name, schema) -> {
        clearResponseDefaults(schema);
        api.getComponents().addSchemas(name, schema);
      });
      ok.setContent(
          content(
              "application/json",
              model == TextResult.class || model == DocumentInfo.class
                  ? resolved.schema
                  : new ArraySchema().items(resolved.schema)));
      return;
    }
    String mime =
        switch (url) {
          case "/api/v1/pdf/convert/pdf-to-word" -> WordConversionUtils.DOCX_MIME;
          case "/api/v1/pdf/images",
              "/api/v1/pdf/convert/pdf-to-images",
              "/api/v1/pdf/pages/split" ->
              "application/zip";
          case "/api/v1/pdf/tables/csv" -> "text/csv";
          default -> "application/pdf";
        };
    ok.setContent(content(mime, new StringSchema().format("binary")));
    ok.addHeaderObject("Content-Disposition", new Header().schema(new StringSchema()));
    if (url.endsWith("/images"))
      for (String name : List.of("X-Images-Total", "X-Images-Exported"))
        ok.addHeaderObject(name, new Header().schema(new IntegerSchema()));
  }

  /**
   * clear响应Defaults。
   *
   * @param schema 传入的 Schema&lt;?&gt; 类型参数 schema
   */
  private static void clearResponseDefaults(Schema<?> schema) {
    schema.setDefault(null);
    schema.setDefaultSetFlag(false);
    if (schema.getProperties() != null)
      schema.getProperties().values().forEach(OpenApiConfig::clearResponseDefaults);
    if (schema.getItems() != null) clearResponseDefaults(schema.getItems());
  }
}
