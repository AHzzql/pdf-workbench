package cn.edu.pdfworkbench.pdf;

import cn.edu.pdfworkbench.ai.*;
import cn.edu.pdfworkbench.exception.*;
import cn.edu.pdfworkbench.model.*;
import cn.edu.pdfworkbench.util.*;
import com.fasterxml.jackson.databind.*;

import java.io.*;
import java.nio.file.*;
import java.security.cert.*;
import java.util.*;
import java.util.zip.*;

import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Standalone PDF dispatcher; no application context or infrastructure
 * credentials.
 */
public final class PdfChild {
    private static final ObjectMapper MAPPER =
            new ObjectMapper()
                    .findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Path directory;
    private final PdfJobRequest request;
    private final Path input;
    private final Path output;

    /**
     * 构造 PdfChild，保存该组件运行时使用的依赖或初始参数。
     *
     * @param directory 用于读写本次文件的目录
     * @param request   调用方提交的请求及输入参数
     */
    private PdfChild(Path directory, PdfJobRequest request) {
        this.directory = directory;
        this.request = request;
        input =
                directory.resolve(request.operation().equals("WORD_TO_PDF") ? "input.docx" : "input.pdf");
        output = directory.resolve("output.bin");
    }

    /**
     * 读取并校验请求，将结果或业务错误写入临时清单后发布；退出码只表明清单是否成功交付。
     *
     * @param input     待读取或转换的输入
     * @param directory 用于读写本次文件的目录
     * @return 换算后的数值或位置；具体单位与参数保持一致
     */
    public static int run(InputStream input, Path directory) {
        PdfJobResult result;
        try {
            byte[] bytes = input.readNBytes(PdfJobRequest.MAX_BYTES + 1);
            PdfJobRequest request;
            try {
                if (bytes.length > PdfJobRequest.MAX_BYTES)
                    throw new IllegalArgumentException("Request too large");
                request = MAPPER.readValue(bytes, PdfJobRequest.class);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
            if (request == null
                    || request.operation() == null
                    || request.maxPages() < 1
                    || request.maxOutput() < 1) throw new IllegalArgumentException("Invalid request");
            result = new PdfChild(directory, request).execute();
        } catch (ApiException e) {
            result = error("API", e.status(), e.code(), e.getMessage());
        } catch (PdfProcessingException e) {
            result = error("PDF", 422, e.getCode(), e.getMessage());
        } catch (PdfParameterException e) {
            result = error("PARAMETER", 400, e.getCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            result = error("INVALID", 400, "INVALID_PARAMETER", "请求参数缺失或格式不正确");
        } catch (IOException e) {
            result = error("IO", 422, "DOCUMENT_INVALID", "文件无法解析");
        } catch (Exception e) {
            result = error("API", 500, "INTERNAL_ERROR", "处理失败");
        }
        try {
            // 业务失败也会写结果清单。先写临时文件再改名，避免父进程读到一半的清单。
            Path temporary = directory.resolve("result.tmp");
            MAPPER.writeValue(temporary.toFile(), result);
            Files.move(temporary, directory.resolve("result.json"), StandardCopyOption.ATOMIC_MOVE);
            return 0;
        } catch (IOException e) {
            return 1;
        }
    }

    /**
     * 计算或读取错误，供本类的调用方使用。
     *
     * @param kind    传入的 String 类型参数 kind
     * @param status  调用方传入的当前状态码或业务状态
     * @param code    传入的 String 类型参数 code
     * @param message 本次阅读或处理的消息
     * @return 本次操作得到的 PdfJobResult
     */
    private static PdfJobResult error(String kind, int status, String code, String message) {
        return new PdfJobResult(null, null, Map.of(), kind, status, code, message);
    }

    /**
     * 计算或读取success，供本类的调用方使用。
     *
     * @param name    传入的 String 类型参数 name
     * @param headers 参与本次处理的响应头集合
     * @return 本次操作得到的 PdfJobResult
     */
    private PdfJobResult success(String name, Map<String, String> headers) {
        return new PdfJobResult(PdfJobResult.mediaType(name), name, headers, null, 200, null, null);
    }

    /**
     * 计算或读取选项，供本类的调用方使用。
     *
     * @param <T>  此声明中使用的泛型类型参数
     * @param type 传入的 Class&lt;T&gt; 类型参数 type
     * @return 本次操作得到的 T
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private <T> T options(Class<T> type) throws IOException {
        return MAPPER.treeToValue(request.options(), type);
    }

    /**
     * 计算或读取field，供本类的调用方使用。
     *
     * @param name 传入的 String 类型参数 name
     * @return 本次操作得到的 JsonNode
     */
    private JsonNode field(String name) {
        return request.options().path(name);
    }

    /**
     * 计算或读取string，供本类的调用方使用。
     *
     * @param name 传入的 String 类型参数 name
     * @return 本次操作得到的 String
     */
    private String string(String name) {
        return field(name).asText(null);
    }

    /**
     * 按操作分派批量转换、单文档处理或保护流程，普通文档先检查页数。
     *
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult execute() throws IOException {
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(output.toString());
        String operation = request.operation();
        if (operation.equals("WORD_TO_PDF"))
            return produced(
                    WordConversionUtils.wordToPdf(input, request.maxPages()), "word-converted.pdf");
        if (operation.equals("MERGE") || operation.equals("IMAGES_TO_PDF")) {
            var sources =
                    java.util.stream.IntStream.range(0, field("count").intValue())
                            .mapToObj(i -> directory.resolve("source-" + i))
                            .toList();
            return operation.equals("MERGE")
                    ? write("merged.pdf", out -> PdfPageTools.merge(sources, request.maxPages(), out))
                    : write(
                    "converted.pdf", out -> PdfPageTools.imagesToPdf(sources, request.maxPages(), out));
        }

        // 页数校验和只读操作共用一次打开，修改类工具仍负责各自的签名、加密和保存策略。
        try (var document = PdfFiles.open(input, request.password())) {
            int pages = document.getNumberOfPages();
            if (pages > request.maxPages())
                throw new ApiException(
                        413,
                        "PAGE_LIMIT",
                        "文档共 " + pages + " 页，超过当前处理上限 " + request.maxPages() + " 页，请拆分文件后处理");
            switch (operation) {
                case "TEXT":
                    return json(PdfTextUtils.extract(document, options(TextOptions.class)));
                case "SEARCH":
                    return json(PdfTextUtils.search(document, options(SearchOptions.class)));
                case "INFO":
                    return json(PdfInfoUtils.read(document));
                case "TABLES":
                    return tables(document);
                case "IMAGES":
                    return images(document, ImageFormat.valueOf(field("format").asText()));
                case "READING":
                    return reading(document);
                case "ANNOTATE":
                    return write(
                            "annotated.pdf",
                            out ->
                                    PdfPageTools.annotate(document, field("page").intValue(), string("text"), out));
                case "ORGANIZE":
                    return write(
                            "organized.pdf",
                            out ->
                                    PdfPageTools.organize(
                                            document,
                                            string("pages"),
                                            field("rotation").intValue(),
                                            string("pageEdits"),
                                            request.maxPages(),
                                            out));
                case "SPLIT":
                    return write("split.zip", out -> PdfPageTools.split(document, string("cuts"), out));
                case "RENDER_PAGES":
                    return write(
                            "pages.zip",
                            out -> PdfPageTools.render(document, string("pages"), string("format"), out));
                case "PDF_TO_WORD":
                    return write(
                            "pdf-converted.docx",
                            out -> WordConversionUtils.pdfToWord(document, directory, string("pages"), out));
            }
        }
        return protection(operation, request.password());
    }

    /**
     * 通过索引层的 isNull 方法处理表格请求。
     *
     * @param document 待处理的文档或文档标识
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult tables(PDDocument document) throws IOException {
        var tables =
                PdfTableUtils.extract(document, MAPPER.treeToValue(field("table"), TableOptions.class));
        var index = field("index");
        if (index.isNull() || index.isMissingNode()) return json(tables);
        int number = index.asInt(-1);
        if (number < 0 || number >= tables.size())
            throw new IllegalArgumentException("Invalid table index");
        Path csv = directory.resolve("table.csv");
        PdfTableUtils.writeCsv(tables.get(number), csv);
        return produced(csv, "table.csv");
    }

    /**
     * 按页抽取文字并依书签或标题切片，检查空正文与正文或片段数量上限。
     *
     * @param document 待处理的文档或文档标识
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult reading(PDDocument document) throws IOException {
        int pages = document.getNumberOfPages();
        if (pages < 1) throw new ApiException(413, "PAGE_LIMIT", "AI 阅读支持 1 至 200 页 PDF");
        var text = PdfTextUtils.extract(document, new TextOptions(null, true));
        if (text.pages().stream().mapToLong(p -> p.text().length()).sum() > 2000000)
            throw new ApiException(413, "TEXT_LIMIT", "文档文字量超过 AI 处理限制");
        var content = AiChunker.split(text, PdfInfoUtils.bookmarks(document));
        if (content.chunks().isEmpty())
            throw new ApiException(422, "NO_TEXT", "文档没有可提取文字，当前不支持扫描件 OCR");
        if (content.chunks().size() > 4000) throw new ApiException(413, "CHUNK_LIMIT", "文档片段数量超过限制");
        return json(new ParsedReadingDocument(pages, document.isEncrypted(), content));
    }

    /**
     * 分派加密、签署、验签、移除签名和水印；移除前复核确认标记。
     *
     * @param operation 传入的 String 类型参数 operation
     * @param password  用于本次文档或账户校验的口令
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult protection(String operation, String password) throws IOException {
        return switch (operation) {
            case "ENCRYPT" -> {
                PdfEncryptionUtils.encrypt(input, password, output, options(EncryptionOptions.class));
                yield produced(output, "encrypted.pdf");
            }
            case "SIGN" -> {
                char[] secret = Objects.toString(string("certificatePassword"), "").toCharArray();
                try (var opts =
                             new SigningOptions(
                                     directory.resolve("certificate.p12"),
                                     secret,
                                     string("alias"),
                                     string("reason"),
                                     string("location"))) {
                    PdfSignatureUtils.sign(input, password, output, opts);
                    yield produced(output, "signed.pdf");
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }
            case "VERIFY" -> json(PdfSignatureUtils.verify(input, password, trustAnchors()));
            case "REMOVE" -> {
                if (!field("confirmed").asBoolean(false))
                    throw new IllegalArgumentException("Confirmation required");
                PdfSignatureUtils.remove(input, password, output);
                yield produced(output, "unsigned.pdf");
            }
            case "WATERMARK_TEXT", "WATERMARK_IMAGE" -> {
                if (operation.equals("WATERMARK_TEXT"))
                    PdfWatermarkUtils.addText(input, password, output, options(TextWatermark.class));
                else
                    PdfWatermarkUtils.addImage(
                            input,
                            password,
                            output,
                            options(ImageWatermark.class).withImage(directory.resolve("watermark.image")));
                yield produced(output, "watermarked.pdf");
            }
            default -> throw new IllegalArgumentException("Unknown operation");
        };
    }

    /**
     * 信任Anchors。
     *
     * @return 按当前筛选或转换规则得到的 List&lt;X509Certificate&gt;
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private List<X509Certificate> trustAnchors() throws IOException {
        if (!field("trust").asBoolean(false)) return List.of();
        try (var stream = Files.newInputStream(directory.resolve("trust.cer"))) {
            var certificates = CertificateFactory.getInstance("X.509").generateCertificates(stream);
            if (certificates.isEmpty()) throw new CertificateException("empty");
            return certificates.stream().map(X509Certificate.class::cast).toList();
        } catch (CertificateException e) {
            throw new PdfProcessingException("CERTIFICATE_INVALID", "信任证书格式错误", e);
        }
    }

    /**
     * 计算或读取有上限的，供本类的调用方使用。
     *
     * @return 本次操作得到的 OutputStream
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private OutputStream bounded() throws IOException {
        return new LimitedOutputStream(
                Files.newOutputStream(output, StandardOpenOption.CREATE_NEW),
                request.maxOutput(),
                PdfChild::outputLimit);
    }

    /**
     * 定义 写入器 的调用约定，具体行为由实现类完成。
     */
    @FunctionalInterface
    private interface Writer {
        /**
         * write 写入器 对应的数据。
         *
         * @param stream 本次处理使用的流
         * @throws IOException 读取、写入或关闭输入输出资源失败
         */
        void write(OutputStream stream) throws IOException;
    }

    /**
     * write PDFChild 对应的数据。
     *
     * @param name   传入的 String 类型参数 name
     * @param writer 本次处理使用的写入器
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult write(String name, Writer writer) throws IOException {
        try (var stream = bounded()) {
            writer.write(stream);
        }
        return success(name, Map.of());
    }

    /**
     * 计算或读取JSON，供本类的调用方使用。
     *
     * @param value 要检查、转换或保存的输入值
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult json(Object value) throws IOException {
        return write(null, stream -> MAPPER.writeValue(stream, value));
    }

    // 有些工具直接生成文件，这里补查最终文件大小；流式写入则由 bounded() 边写边限制。

    /**
     * 校验工具直接生成的文件大小，按需要归到统一输出文件后返回清单。
     *
     * @param path 本次操作涉及的路径
     * @param name 传入的 String 类型参数 name
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult produced(Path path, String name) throws IOException {
        checkSize(Files.size(path));
        if (!path.equals(output)) Files.move(path, output);
        return success(name, Map.of());
    }

    /**
     * 将原始图片流、可解码的导出图与来源清单打包；解码失败保留原流和诊断。
     *
     * @param document 待处理的文档或文档标识
     * @param format   要求导出的文件格式
     * @return 本次操作得到的 PdfJobResult
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private PdfJobResult images(PDDocument document, ImageFormat format) throws IOException {
        var images = PdfImageUtils.extractAndExport(document, directory, format);
        if (images.isEmpty()) throw new ApiException(422, "NO_IMAGES_FOUND", "文档没有可提取图片");
        List<Map<String, Object>> manifest = new ArrayList<>();
        long total = 0;
        int exported = 0;
        try (var zip = new ZipOutputStream(bounded())) {
            for (var pair : images) {
                var image = pair.source();
                byte[] raw = image.rawData();
                total += raw.length;
                checkSize(total);
                zip.putNextEntry(new ZipEntry(image.id() + ".bin"));
                zip.write(raw);
                zip.closeEntry();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", image.id());
                item.put("rawFile", image.id() + ".bin");
                item.put("source", image.source());
                item.put("width", image.width());
                item.put("height", image.height());
                item.put("filters", image.filters());
                item.put("occurrences", image.occurrences());
                var path = pair.export().file();
                if (path != null) {
                    exported++;
                    total += Files.size(path);
                    checkSize(total);
                    String name = path.getFileName().toString();
                    zip.putNextEntry(new ZipEntry(name));
                    Files.copy(path, zip);
                    zip.closeEntry();
                    item.put("file", name);
                    item.put("status", "EXPORTED");
                } else {
                    item.put("status", "RAW_ONLY");
                    item.put("diagnostic", Objects.toString(pair.export().diagnostic(), "图片不可解码"));
                }
                manifest.add(item);
            }
            byte[] bytes = MAPPER.writeValueAsBytes(manifest);
            checkSize(total + bytes.length);
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(bytes);
            zip.closeEntry();
        }
        return success(
                "images.zip",
                Map.of(
                        "X-Images-Total",
                        Integer.toString(images.size()),
                        "X-Images-Exported",
                        Integer.toString(exported)));
    }

    /**
     * 检查大小。
     *
     * @param size 本次处理使用的大小
     */
    private void checkSize(long size) {
        if (size > request.maxOutput()) throw outputLimit();
    }

    /**
     * 输出限额。
     *
     * @return 本次操作得到的 ApiException
     */
    private static ApiException outputLimit() {
        return new ApiException(413, "OUTPUT_LIMIT", "输出数据超过大小限制");
    }
}
