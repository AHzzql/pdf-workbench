package cn.edu.pdfworkbench.pdf;

import cn.edu.pdfworkbench.exception.ApiException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.function.Supplier;

/** 写入前按实际字节数扣减上限，不依赖上传声明的长度或压缩前的大小。 */
final class LimitedOutputStream extends FilterOutputStream {
  private long remaining;
  private final Supplier<ApiException> overflow;

  /**
   * 构造 LimitedOutputStream，保存该组件运行时使用的依赖或初始参数。
   *
   * @param out 传入的 OutputStream 类型参数 out
   * @param limit 本次操作允许的上限
   * @param overflow 由本方法按约定调用的超限回调
   */
  LimitedOutputStream(OutputStream out, long limit, Supplier<ApiException> overflow) {
    super(out);
    remaining = limit;
    this.overflow = overflow;
  }

  /**
   * 处理 有上限的输出流 中的 reserve 操作。
   *
   * @param length 要处理的数据长度
   */
  private void reserve(int length) {
    if (length > remaining) throw overflow.get();
    remaining -= length;
  }

  /**
   * write 有上限的输出流 对应的数据。
   *
   * @param value 要检查、转换或保存的输入值
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  public void write(int value) throws IOException {
    reserve(1);
    out.write(value);
  }

  /**
   * write 有上限的输出流 对应的数据。
   *
   * @param bytes 实际输入的原始字节
   * @param offset 起始偏移，单位沿用调用方约定
   * @param length 要处理的数据长度
   * @throws IOException 读取、写入或关闭输入输出资源失败
   */
  @Override
  public void write(byte[] bytes, int offset, int length) throws IOException {
    // 整块预扣额度后直接写底层输出流，避免经由逐字节写入再扣一次。
    reserve(length);
    out.write(bytes, offset, length);
  }
}
