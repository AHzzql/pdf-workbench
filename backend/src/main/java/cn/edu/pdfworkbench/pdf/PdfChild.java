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
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Path directory;
    private final PdfJobRequest request;
    private final Path input;
    private final Path output;

    private PdfChild(Path directory, PdfJobRequest request) {
        this.directory = directory;
        this.request = request;
        input = directory.resolve(request.operation().equals("WORD_TO_PDF") ? "input.docx" : "input.pdf");
        output = directory.resolve("output.bin");
    }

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
            if (request == null || request.operation() == null || request.maxPages() < 1 || request.maxOutput() < 1)
                throw new IllegalArgumentException("Invalid request");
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
            Path temporary = directory.resolve("result.tmp");
            MAPPER.writeValue(temporary.toFile(), result);
            Files.move(temporary, directory.resolve("result.json"), StandardCopyOption.ATOMIC_MOVE);
            return 0;
        } catch (IOException e) {
            return 1;
        }
    }

    private static PdfJobResult error(String kind, int status, String code, String message) {
        return new PdfJobResult(null, null, Map.of(), kind, status, code, message);
    }

    private PdfJobResult success(String name, Map<String, String> headers) {
        return new PdfJobResult(PdfJobResult.mediaType(name), name, headers, null, 200, null, null);
    }

    private <T> T options(Class<T> type) throws IOException {
        return MAPPER.treeToValue(request.options(), type);
    }

    private JsonNode field(String name) {
        return request.options().path(name);
    }

    private String string(String name) {
        return field(name).asText(null);
    }

    private PdfJobResult execute() throws IOException {
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(output.toString());
        String operation = request.operation();
        if (operation.equals("WORD_TO_PDF"))
            return produced(WordConversionUtils.wordToPdf(input, request.maxPages()), "word-converted.pdf");
        if (operation.equals("MERGE") || operation.equals("IMAGES_TO_PDF")) {
            var sources = java.util.stream.IntStream.range(0, field("count").intValue())
                    .mapToObj(i -> directory.resolve("source-" + i)).toList();
            return operation.equals("MERGE")
                    ? write("merged.pdf", out -> PdfPageTools.merge(sources, request.maxPages(), out))
                    : write("converted.pdf", out -> PdfPageTools.imagesToPdf(sources, request.maxPages(), out));
        }

        // 页数校验和只读操作共用一次打开，修改类工具仍负责各自的签名、加密和保存策略。
        try (var document = PdfFiles.open(input, request.password())) {
            int pages = document.getNumberOfPages();
            if (pages > request.maxPages())
                throw new ApiException(413, "PAGE_LIMIT",
                        "文档共 " + pages + " 页，超过当前处理上限 " + request.maxPages() + " 页，请拆分文件后处理");
            switch (operation) {
                case "TEXT": return json(PdfTextUtils.extract(document, options(TextOptions.class)));
                case "SEARCH": return json(PdfTextUtils.search(document, options(SearchOptions.class)));
                case "INFO": return json(PdfInfoUtils.read(document));
                case "TABLES": return tables(document);
                case "IMAGES": return images(document, ImageFormat.valueOf(field("format").asText()));
                case "READING": return reading(document);
                case "ANNOTATE": return write("annotated.pdf", out ->
                        PdfPageTools.annotate(document, field("page").intValue(), string("text"), out));
                case "ORGANIZE": return write("organized.pdf", out -> PdfPageTools.organize(document, string("pages"),
                        field("rotation").intValue(), string("pageEdits"), request.maxPages(), out));
                case "SPLIT": return write("split.zip", out -> PdfPageTools.split(document, string("cuts"), out));
                case "RENDER_PAGES": return write("pages.zip", out ->
                        PdfPageTools.render(document, string("pages"), string("format"), out));
                case "PDF_TO_WORD": return write("pdf-converted.docx", out ->
                        WordConversionUtils.pdfToWord(document, directory, string("pages"), out));
            }
        }
        return protection(operation, request.password());
    }

    private PdfJobResult tables(PDDocument document) throws IOException {
        var tables = PdfTableUtils.extract(document, MAPPER.treeToValue(field("table"), TableOptions.class));
        var index = field("index");
        if (index.isNull() || index.isMissingNode()) return json(tables);
        int number = index.asInt(-1);
        if (number < 0 || number >= tables.size()) throw new IllegalArgumentException("Invalid table index");
        Path csv = directory.resolve("table.csv");
        PdfTableUtils.writeCsv(tables.get(number), csv);
        return produced(csv, "table.csv");
    }

    private PdfJobResult reading(PDDocument document) throws IOException {
        int pages = document.getNumberOfPages();
        if (pages < 1) throw new ApiException(413, "PAGE_LIMIT", "AI 阅读支持 1 至 200 页 PDF");
        var text = PdfTextUtils.extract(document, new TextOptions(null, true));
        if (text.pages().stream().mapToLong(p -> p.text().length()).sum() > 2000000)
            throw new ApiException(413, "TEXT_LIMIT", "文档文字量超过 AI 处理限制");
        var content = AiChunker.split(text, PdfInfoUtils.bookmarks(document));
        if (content.chunks().isEmpty())
            throw new ApiException(422, "NO_TEXT", "文档没有可提取文字，当前不支持扫描件 OCR");
        if (content.chunks().size() > 4000)
            throw new ApiException(413, "CHUNK_LIMIT", "文档片段数量超过限制");
        return json(new ParsedReadingDocument(pages, document.isEncrypted(), content));
    }

    private PdfJobResult protection(String operation, String password) throws IOException {
        return switch (operation) {
            case "ENCRYPT" -> {
                PdfEncryptionUtils.encrypt(input, password, output, options(EncryptionOptions.class));
                yield produced(output, "encrypted.pdf");
            }
            case "SIGN" -> {
                char[] secret = Objects.toString(string("certificatePassword"), "").toCharArray();
                try (var opts = new SigningOptions(directory.resolve("certificate.p12"), secret, string("alias"),
                        string("reason"), string("location"))) {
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
                    PdfWatermarkUtils.addImage(input, password, output,
                            options(ImageWatermark.class).withImage(directory.resolve("watermark.image")));
                yield produced(output, "watermarked.pdf");
            }
            default -> throw new IllegalArgumentException("Unknown operation");
        };
    }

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

    private OutputStream bounded() throws IOException {
        return new LimitedOutputStream(Files.newOutputStream(output, StandardOpenOption.CREATE_NEW),
                request.maxOutput(), PdfChild::outputLimit);
    }

    @FunctionalInterface
    private interface Writer {
        void write(OutputStream stream) throws IOException;
    }

    private PdfJobResult write(String name, Writer writer) throws IOException {
        try (var stream = bounded()) {
            writer.write(stream);
        }
        return success(name, Map.of());
    }

    private PdfJobResult json(Object value) throws IOException {
        return write(null, stream -> MAPPER.writeValue(stream, value));
    }

    private PdfJobResult produced(Path path, String name) throws IOException {
        checkSize(Files.size(path));
        if (!path.equals(output)) Files.move(path, output);
        return success(name, Map.of());
    }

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
        return success("images.zip", Map.of("X-Images-Total", Integer.toString(images.size()),
                "X-Images-Exported", Integer.toString(exported)));
    }

    private void checkSize(long size) {
        if (size > request.maxOutput())
            throw outputLimit();
    }

    private static ApiException outputLimit() {
        return new ApiException(413, "OUTPUT_LIMIT", "输出数据超过大小限制");
    }
}
