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

    LimitedOutputStream(OutputStream out, long limit, Supplier<ApiException> overflow) {
        super(out);
        remaining = limit;
        this.overflow = overflow;
    }

    private void reserve(int length) {
        if (length > remaining) throw overflow.get();
        remaining -= length;
    }

    @Override public void write(int value) throws IOException {
        reserve(1);
        out.write(value);
    }

    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
        reserve(length);
        out.write(bytes, offset, length);
    }
}
