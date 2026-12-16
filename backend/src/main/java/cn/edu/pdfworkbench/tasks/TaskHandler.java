package cn.edu.pdfworkbench.tasks;

/** Implementations own domain context during execution and the deferred fenced commit. */
public interface TaskHandler {
  // 返回的是待提交的业务操作，不是另起线程；任务存储会先确认租约，再调用它。
  /**
   * 完成耗时计算并返回结果写入回调；回调会在复核租约后纳入成功事务。
   *
   * @param task 本次执行的任务及其状态信息
   * @return 本次操作得到的 Runnable
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  Runnable execute(TaskStore.Task task) throws Exception;
}
