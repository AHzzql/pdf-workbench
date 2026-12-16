package cn.edu.pdfworkbench.pdf;

import cn.edu.pdfworkbench.exception.*;
import cn.edu.pdfworkbench.util.PdfFiles;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;

import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * PDF 任务父进程入口，限制并发和文件大小、校验结果并管理临时目录。
 */
@Service
public class PdfExecutor implements AutoCloseable {
    private final ObjectMapper mapper;
    private final Semaphore slots;
    private final int maxPages;
    private final long maxOutput;
    private final Path root;
    private final PdfProcessRunner runner = new PdfProcessRunner();
    private static final Map<String, Long> ATTACHMENTS =
            Map.of("certificate.p12", 5242880L, "trust.cer", 5242880L, "watermark.image", 20971520L);

    /**
     * 组装 PDF 工作进程执行入口与资源限制。
     *
     * @param mapper      传入的 ObjectMapper 类型参数 mapper
     * @param concurrency 传入的 int 类型参数 concurrency
     * @param maxPages    页码集合的上限；等于上限时是否允许由下方校验决定
     * @param maxOutput   输出的上限；等于上限时是否允许由下方校验决定
     * @param root        传入的 String 类型参数 root
     */
    @Autowired
    public PdfExecutor(
            ObjectMapper mapper,
            @Value("${workbench.max-concurrent-jobs:2}") int concurrency,
            @Value("${workbench.max-pages:300}") int maxPages,
            @Value("${workbench.max-output-bytes:209715200}") long maxOutput,
            @Value("${workbench.temporary-root:${java.io.tmpdir}}") String root) {
        if (concurrency < 1 || maxPages < 1 || maxOutput < 1)
            throw new IllegalArgumentException("Invalid PDF limits");
        this.mapper = mapper;
        this.slots = new Semaphore(concurrency);
        this.maxPages = maxPages;
        this.maxOutput = maxOutput;
        this.root = Path.of(root).toAbsolutePath();
    }

    /**
     * 定义 结果读取器 的调用约定，具体行为由实现类完成。
     */
    @FunctionalInterface
    public interface ResultReader<T> {
        /**
         * read 结果读取器 对应的数据。
         *
         * @param input  待读取或转换的输入
         * @param output 输出位置或输出流
         * @param result 本次处理使用的结果
         * @return 本次操作得到的 T
         * @throws IOException 读取、写入或关闭输入输出资源失败
         */
        T read(Path input, Path output, PdfJobResult result) throws IOException;
    }

    /**
     * 暂存输入并启动独立 PDF 进程，在工作目录回收前读取已核验的结果。
     *
     * @param <T>         此声明中使用的泛型类型参数
     * @param file        本次操作使用的文件
     * @param password    用于本次文档或账户校验的口令
     * @param operation   传入的 String 类型参数 operation
     * @param options     控制本次操作的选项
     * @param attachments 随文档一同提交的附件
     * @param reader      用于消费结果的读取回调
     * @return 本次操作得到的 T
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    public <T> T execute(
            MultipartFile file,
            String password,
            String operation,
            Object options,
            Map<String, MultipartFile> attachments,
            ResultReader<T> reader)
            throws IOException {
        return execute(
                Collections.singletonList(file), password, operation, options, attachments, false, reader);
    }

    /**
     * 保留上传顺序处理批量文档，根据具体操作检查文件数量和预算。
     *
     * @param <T>       此声明中使用的泛型类型参数
     * @param files     参与本次处理的文件集合
     * @param operation 传入的 String 类型参数 operation
     * @param reader    用于消费结果的读取回调
     * @return 本次操作得到的 T
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    public <T> T executeBatch(List<MultipartFile> files, String operation, ResultReader<T> reader)
            throws IOException {
        if (!Set.of("MERGE", "IMAGES_TO_PDF").contains(operation))
            throw new IllegalArgumentException("Unknown batch operation");
        int minimum = operation.equals("MERGE") ? 2 : 1;
        if (files.size() < minimum || files.size() > 20)
            throw new PdfParameterException("FILE_COUNT", "请选择 " + minimum + " 至 20 个文件");
        return execute(files, null, operation, Map.of("count", files.size()), Map.of(), true, reader);
    }

    /**
     * 暂存输入并启动独立 PDF 进程，在工作目录回收前读取已核验的结果。
     *
     * @param <T>         此声明中使用的泛型类型参数
     * @param files       参与本次处理的文件集合
     * @param password    用于本次文档或账户校验的口令
     * @param operation   传入的 String 类型参数 operation
     * @param options     控制本次操作的选项
     * @param attachments 随文档一同提交的附件
     * @param batch       是否启用「batch」所对应的行为
     * @param reader      用于消费结果的读取回调
     * @return 本次操作得到的 T
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private <T> T execute(
            List<MultipartFile> files,
            String password,
            String operation,
            Object options,
            Map<String, MultipartFile> attachments,
            boolean batch,
            ResultReader<T> reader)
            throws IOException {
        if (!ATTACHMENTS.keySet().containsAll(attachments.keySet()))
            throw new IllegalArgumentException("Unknown attachment");
        // 并发名额覆盖上传暂存、子进程处理和结果读取；名额用尽直接返回 429，不把请求堆进等待队列。
        if (!slots.tryAcquire()) throw new ApiException(429, "CAPACITY_EXCEEDED", "同时处理任务已达上限");
        try (var workspace = createWorkspace()) {
            Path dir = workspace.path();
            boolean word = operation.equals("WORD_TO_PDF");
            Path input = dir.resolve(batch ? "source-0" : word ? "input.docx" : "input.pdf");
            // 同批主文档共享 50 MiB 预算；签名证书、图片水印等附件另有限额。
            long remaining = 52428800L;
            for (int i = 0; i < files.size(); i++) {
                Path path = upload(files.get(i), batch ? dir.resolve("source-" + i) : input, remaining);
                remaining -= Files.size(path);
                if (!word && !operation.equals("IMAGES_TO_PDF") && !PdfFiles.hasHeader(path))
                    throw new ApiException(415, "UNSUPPORTED_FORMAT", "文件不是 PDF 格式");
            }
            for (var entry : attachments.entrySet())
                upload(entry.getValue(), dir.resolve(entry.getKey()), ATTACHMENTS.get(entry.getKey()));
            long limit = operation.equals("READING") ? Math.min(maxOutput, 33554432L) : maxOutput;
            byte[] request =
                    requestBytes(
                            new PdfJobRequest(
                                    operation,
                                    password,
                                    mapper.valueToTree(options),
                                    operation.equals("READING") ? Math.min(maxPages, 200) : maxPages,
                                    limit));
            try {
                runner.run(command(dir), dir, request, Duration.ofSeconds(90), 536870912L);
            } finally {
                Arrays.fill(request, (byte) 0);
            }
            // 子进程正常退出不等于操作成功。先检查结果清单的错误、媒体类型和响应头，再读取输出文件。
            Path manifest = dir.resolve("result.json");
            if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS) || Files.size(manifest) > 16384)
                throw invalid();
            PdfJobResult result;
            try {
                result = mapper.readValue(manifest.toFile(), PdfJobResult.class);
            } catch (IOException | RuntimeException e) {
                throw invalid();
            }
            if (result == null || result.headers() == null) throw invalid();
            if (result.errorKind() != null) {
                if (result.code() == null
                        || !result.code().matches("[A-Z][A-Z0-9_]{0,79}")
                        || result.message() == null
                        || result.message().length() > 1024
                        || result.status() < 400
                        || result.status() > 599) throw invalid();
                switch (result.errorKind()) {
                    case "API" -> throw new ApiException(result.status(), result.code(), result.message());
                    case "PDF" -> throw new PdfProcessingException(result.code(), result.message());
                    case "PARAMETER" -> throw new PdfParameterException(result.code(), result.message());
                    case "INVALID" -> throw new IllegalArgumentException("Invalid PDF parameters");
                    case "IO" -> throw new IOException("PDF document could not be parsed");
                    default -> throw invalid();
                }
            }
            if (result.status() != 200
                    || result.contentType() == null
                    || !result.contentType().equals(PdfJobResult.mediaType(result.downloadName())))
                throw invalid();
            for (var h : result.headers().entrySet())
                if (!Set.of("X-Images-Total", "X-Images-Exported").contains(h.getKey())
                        || h.getValue() == null
                        || !h.getValue().matches("[0-9]{1,10}")) throw invalid();
            Path output = dir.resolve("output.bin");
            if (!Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS)) throw invalid();
            if (Files.size(output) > limit) throw new ApiException(413, "OUTPUT_LIMIT", "输出数据超过大小限制");
            return reader.read(input, output, result);
        } finally {
            slots.release();
        }
    }

    // 先清理任务目录再归还并发名额。资源块会把清理异常附加到原始异常上。

    /**
     * 承载 工作区 的结构化数据，字段由构造参数定义。
     */
    private record Workspace(Path path) implements Closeable {
        /**
         * 关闭当前对象持有的资源，结束后不再继续使用该实例。
         *
         * @throws IOException 读取、写入或关闭输入输出资源失败
         */
        @Override
        public void close() throws IOException {
            FileSystemUtils.deleteRecursively(path);
        }
    }

    /**
     * 创建工作区。
     *
     * @return 本次操作得到的 Workspace
     * @throws PdfProcessingException PDF 解析、处理或输出失败
     */
    private Workspace createWorkspace() throws PdfProcessingException {
        try {
            return new Workspace(Files.createTempDirectory(root, "pdf-workbench-"));
        } catch (IOException e) {
            throw new PdfProcessingException("OUTPUT_CREATE_FAILED", "处理工作目录无法创建", e);
        }
    }

    /**
     * 把任务参数编码成有限大小的标准输入，并擦除中间缓冲区。
     *
     * @param request 调用方提交的请求及输入参数
     * @return 本次操作得到的 byte[]
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private byte[] requestBytes(PdfJobRequest request) throws IOException {
        var buffer =
                new ByteArrayOutputStream(4096) {
                    /**
                     * 处理 (匿名实现) 中的 clear 操作。
                     */
                    void clear() {
                        Arrays.fill(buf, (byte) 0);
                    }
                };
        try {
            mapper.writeValue(
                    new LimitedOutputStream(
                            buffer,
                            PdfJobRequest.MAX_BYTES,
                            () -> new ApiException(400, "PDF_REQUEST_LIMIT", "PDF 处理参数超过大小限制")),
                    request);
            return buffer.toByteArray();
        } catch (IOException error) {
            for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause())
                if (cause instanceof ApiException api && api.code().equals("PDF_REQUEST_LIMIT")) throw api;
            throw error;
        } finally {
            buffer.clear();
        }
    }

    /**
     * 先检查文件声明大小，再按剩余预算写入新建文件，避免覆盖同名文件或写超限。
     *
     * @param file   本次操作使用的文件
     * @param target 输出目标
     * @param limit  本次操作允许的上限
     * @return 本次操作得到的 Path
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    private static Path upload(MultipartFile file, Path target, long limit) throws IOException {
        if (file == null || file.isEmpty()) throw new ApiException(400, "FILE_REQUIRED", "请选择文件");
        if (file.getSize() > limit) throw fileTooLarge();
        try (var input = file.getInputStream();
             var output =
                     new LimitedOutputStream(
                             Files.newOutputStream(target, StandardOpenOption.CREATE_NEW),
                             limit,
                             PdfExecutor::fileTooLarge)) {
            input.transferTo(output);
        } catch (IOException e) {
            throw new PdfProcessingException("OUTPUT_CREATE_FAILED", "上传暂存文件无法写入", e);
        }
        return target;
    }

    /**
     * 文件TooLarge。
     *
     * @return 本次操作得到的 ApiException
     */
    private static ApiException fileTooLarge() {
        return new ApiException(413, "FILE_TOO_LARGE", "上传文件超过大小限制");
    }

    /**
     * 计算或读取无效，供本类的调用方使用。
     *
     * @return 本次操作得到的 ApiException
     */
    private static ApiException invalid() {
        return new ApiException(503, "PDF_RESULT_INVALID", "PDF 处理结果不可用");
    }

    /**
     * 设置子进程的内存和临时路径，按当前部署方式选择可执行 JAR 或类路径启动。
     *
     * @param dir 本次操作使用的工作目录
     * @return 按当前筛选或转换规则得到的 List&lt;String&gt;
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    static List<String> command(Path dir) throws IOException {
        String executable =
                Path.of(
                                System.getProperty("java.home"),
                                "bin",
                                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java")
                        .toString();
        var args =
                new ArrayList<String>(
                        List.of(
                                executable,
                                "-Xmx384m",
                                "-XX:MaxDirectMemorySize=64m",
                                "-XX:MaxMetaspaceSize=128m",
                                "-XX:-UsePerfData",
                                "-XX:+ExitOnOutOfMemoryError",
                                "-XX:-HeapDumpOnOutOfMemoryError",
                                "-Djava.awt.headless=true",
                                "-Dfile.encoding=UTF-8",
                                "-Djava.io.tmpdir=" + dir,
                                "-Duser.home=" + dir,
                                "-XX:ErrorFile=" + dir.resolve("jvm-error.log")));
        String cp = System.getProperty("java.class.path");
        String[] entries = cp.split(java.util.regex.Pattern.quote(File.pathSeparator));
        if (entries.length == 1 && entries[0].endsWith(".jar")) {
            Path jar = Path.of(entries[0]).toAbsolutePath();
            try (var archive = new java.util.jar.JarFile(jar.toFile())) {
                var manifest = archive.getManifest();
                if (manifest != null
                        && "cn.edu.pdfworkbench.PdfWorkbenchApplication"
                        .equals(manifest.getMainAttributes().getValue("Start-Class"))) {
                    args.addAll(List.of("-jar", jar.toString(), "--pdf-child"));
                    return args;
                }
            }
        }
        cp = System.getProperty("surefire.test.class.path", cp);
        cp =
                Arrays.stream(cp.split(java.util.regex.Pattern.quote(File.pathSeparator)))
                        .map(s -> Path.of(s).toAbsolutePath().toString())
                        .collect(java.util.stream.Collectors.joining(File.pathSeparator));
        args.addAll(List.of("-cp", cp, "cn.edu.pdfworkbench.PdfWorkbenchApplication", "--pdf-child"));
        return args;
    }

    /**
     * 关闭当前对象持有的资源，结束后不再继续使用该实例。
     *
     * @throws IOException 读取、写入或关闭输入输出资源失败
     */
    @PreDestroy
    @Override
    public void close() throws IOException {
        runner.close();
    }
}
