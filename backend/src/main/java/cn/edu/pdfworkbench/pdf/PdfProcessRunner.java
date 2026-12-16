package cn.edu.pdfworkbench.pdf;

import cn.edu.pdfworkbench.exception.ApiException;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bounded process lifetime for a single PDF operation; request bytes are
 * consumed and cleared.
 */
public final class PdfProcessRunner implements AutoCloseable {
  private static final int MAX_REQUEST_BYTES = 65536;
  private static final int MAX_WORKSPACE_FILES = 4096;
  private final Set<Process> active = ConcurrentHashMap.newKeySet();
  private final Object lifecycle = new Object();
  private volatile boolean closed;

  /**
   * 用虚拟线程写入请求，同时检查运行时间和磁盘用量，退出后回收进程并擦除请求字节。
   *
   * @param command 用于本次处理的子进程命令及参数
   * @param directory 用于读写本次文件的目录
   * @param request 调用方提交的请求及输入参数
   * @param timeout 本次操作允许等待的时长
   * @param workspaceLimit 本次处理使用的工作区限额
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  public void run(
      List<String> command, Path directory, byte[] request, Duration timeout, long workspaceLimit)
      throws IOException {
    Objects.requireNonNull(request);
    Process process = null;
    Thread writer = null;
    try {
      if (request.length > MAX_REQUEST_BYTES)
        throw new ApiException(400, "PDF_REQUEST_LIMIT", "PDF 处理参数超过大小限制");
      if (timeout.isZero()
          || timeout.isNegative()
          || timeout.compareTo(Duration.ofMinutes(5)) > 0
          || workspaceLimit < 1) throw new IllegalArgumentException("Invalid PDF process limits");
      long deadline = System.nanoTime() + timeout.toNanos();
      var builder = new ProcessBuilder(List.copyOf(command));
      builder.directory(directory.toFile());
      builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
      builder.redirectError(ProcessBuilder.Redirect.DISCARD);
      configureEnvironment(builder.environment(), directory);
      synchronized (lifecycle) {
        if (closed) throw unavailable();
        try {
          process = builder.start();
        } catch (IOException e) {
          throw unavailable();
        }
        active.add(process);
      }
      Process child = process;
      var writeFailure = new AtomicReference<IOException>();
      // 标准输入写入可能等待子进程读管道。另用虚拟线程写入，当前线程仍可检查超时和磁盘占用。
      writer =
          Thread.ofVirtual()
              .name("pdf-request-writer")
              .start(() -> {
                try (var input = child.getOutputStream()) {
                  input.write(request);
                } catch (IOException e) {
                  writeFailure.set(e);
                }
              });
      while (true) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        checkWorkspace(directory, workspaceLimit);
        if (System.nanoTime() >= deadline) throw new ApiException(504, "PDF_TIMEOUT", "PDF 处理超时");
        if (process.waitFor(25, TimeUnit.MILLISECONDS)) break;
      }
      checkWorkspace(directory, workspaceLimit);
      joinWriter(writer);
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
      if (closed || writer.isAlive() || process.exitValue() != 0 || writeFailure.get() != null)
        throw new ApiException(503, "PDF_PROCESS_FAILED", "PDF 处理进程未能完成任务");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(503, "PDF_INTERRUPTED", "PDF 处理已中断");
    } finally {
      try {
        if (process != null) {
          try {
            terminate(process);
          } catch (IOException failure) {
            closed = true;
            throw failure;
          } finally {
            if (!process.isAlive()) active.remove(process);
          }
        }
      } finally {
        // Terminating the child closes the pipe even when it never reads stdin.
        if (writer != null) joinWriter(writer);
        Arrays.fill(request, (byte) 0);
      }
    }
  }

  /**
   * 为子进程建立最小环境并使用本次任务的临时目录。
   *
   * @param environment 参与本次处理的environment集合
   * @param directory 用于读写本次文件的目录
   */
  static void configureEnvironment(Map<String, String> environment, Path directory) {
    var system = new HashMap<String, String>();
    environment.forEach((name, value) -> {
      if (name.equalsIgnoreCase("SystemRoot") || name.equalsIgnoreCase("WINDIR"))
        system.put(name, value);
    });
    environment.clear();
    environment.putAll(system);
    environment.put("TEMP", directory.toAbsolutePath().toString());
    environment.put("TMP", directory.toAbsolutePath().toString());
  }

  /**
   * 遍历工作目录核对条目数量及普通文件体积，发现链接或非预期文件即拒绝。
   *
   * @param directory 用于读写本次文件的目录
   * @param limit 本次操作允许的上限
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void checkWorkspace(Path directory, long limit) throws IOException {
    try {
      Files.walkFileTree(
          directory,
          new SimpleFileVisitor<>() {
            private long total;
            private int count;

            /**
             * preVisitDirectory。
             *
             * @param path 本次操作涉及的路径
             * @param attributes 本次处理使用的属性
             * @return 本次操作得到的 FileVisitResult
             */
            @Override
            public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) {
              return inspect(attributes);
            }

            /**
             * 访问文件。
             *
             * @param path 本次操作涉及的路径
             * @param attributes 本次处理使用的属性
             * @return 本次操作得到的 FileVisitResult
             */
            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
              return inspect(attributes);
            }

            /**
             * 访问文件Failed。
             *
             * @param path 本次操作涉及的路径
             * @param failure 本次处理使用的失败
             * @return 本次操作得到的 FileVisitResult
             * @throws IOException 读取、写入或关闭输入输出资源失败
             */
            @Override
            public FileVisitResult visitFileFailed(Path path, IOException failure)
                throws IOException {
              // Writer removes its profile lock while the job is still running.
              if (!path.equals(directory) && failure instanceof NoSuchFileException)
                return FileVisitResult.CONTINUE;
              throw failure;
            }

            /**
             * 处理 (匿名实现) 中的 inspect 操作。
             *
             * @param attributes 本次处理使用的属性
             * @return 本次操作得到的 FileVisitResult
             */
            private FileVisitResult inspect(BasicFileAttributes attributes) {
              if (++count > MAX_WORKSPACE_FILES
                  || attributes.isSymbolicLink()
                  || attributes.isOther()) throw workspaceLimit();
              if (attributes.isRegularFile()) {
                long size = attributes.size();
                if (size > limit - total) throw workspaceLimit();
                total += size;
              }
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException failure) {
      throw new ApiException(500, "PDF_WORKSPACE_UNAVAILABLE", "PDF 处理工作目录无法读取");
    }
  }

  /**
   * 工作区限额。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException workspaceLimit() {
    return new ApiException(413, "PDF_WORKSPACE_LIMIT", "PDF 处理工作目录超过资源限制");
  }

  /**
   * 计算或读取unavailable，供本类的调用方使用。
   *
   * @return 本次操作得到的 ApiException
   */
  private static ApiException unavailable() {
    return new ApiException(503, "PDF_PROCESS_UNAVAILABLE", "PDF 处理进程暂不可用");
  }

  /**
   * join写入器。
   *
   * @param writer 本次处理使用的写入器
   */
  private static void joinWriter(Thread writer) {
    boolean interrupted = Thread.interrupted();
    try {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (writer.isAlive() && System.nanoTime() < deadline) {
        try {
          writer.join(100);
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
    } finally {
      if (interrupted) Thread.currentThread().interrupt();
    }
  }

  /**
   * 处理 PDF进程Runner 中的 terminate 操作。
   *
   * @param process 本次处理使用的进程
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  private static void terminate(Process process) throws IOException {
    boolean interrupted = Thread.interrupted();
    try {
      if (!process.isAlive()) return;
      var descendants = process.descendants().toList();
      descendants.forEach(ProcessHandle::destroyForcibly);
      process.destroyForcibly();
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (process.isAlive() && System.nanoTime() < deadline) {
        try {
          process.waitFor(100, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
      if (process.isAlive() || descendants.stream().anyMatch(ProcessHandle::isAlive))
        throw new IOException("PDF process termination failed");
    } finally {
      if (interrupted) Thread.currentThread().interrupt();
    }
  }

  /**
   * 在锁内停止接收新进程并复制活跃清单，再在锁外逐个终止。
   *
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  public void close() throws IOException {
    List<Process> children;
    synchronized (lifecycle) {
      closed = true;
      // 关闭与启动共用同一把锁，先冻结进程清单，再在锁外逐个终止。
      children = List.copyOf(active);
    }
    IOException failure = null;
    for (Process process : children) {
      try {
        terminate(process);
      } catch (IOException e) {
        failure = e;
      } finally {
        if (!process.isAlive()) active.remove(process);
      }
    }
    if (failure != null) throw failure;
  }
}
