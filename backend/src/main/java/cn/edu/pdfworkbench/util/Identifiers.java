package cn.edu.pdfworkbench.util;

import cn.edu.pdfworkbench.exception.ApiException;
import java.util.regex.Pattern;

/**
 * 封装 Identifiers 的状态与操作，供所属模块复用。
 */
public final class Identifiers {
  private static final Pattern UUID =
      Pattern.compile("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");

  /**
   * 构造 Identifiers，使用类中定义的默认初始状态。
   */
  private Identifiers() {}

  /**
   * 判断唯一标识。
   *
   * @param value 要检查、转换或保存的输入值
   * @return 条件满足时为 true，否则为 false
   */
  public static boolean isUuid(String value) {
    return value != null && UUID.matcher(value).matches();
  }

  /**
   * require唯一标识。
   *
   * @param value 要检查、转换或保存的输入值
   */
  public static void requireUuid(String value) {
    if (!isUuid(value)) throw new ApiException(400, "INVALID_ID", "标识格式不正确");
  }
}
