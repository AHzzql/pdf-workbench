package cn.edu.pdfworkbench.tasks;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 保存任务运行角色与资源限制，构造时拒绝不合法的容量、租约和超时组合。
 */
@Component
public record TaskSettings(
    @Value("${tasks.namespace:pdf-workbench.tasks.v1}") String namespace,
    @Value("${tasks.role:web}") String role,
    @Value("${tasks.lease-seconds:30}") int leaseSeconds,
    @Value("${tasks.max-pending:128}") int maxPending,
    @Value("${tasks.max-attempts:3}") int maxAttempts,
    @Value("${tasks.timeout-seconds:900}") int timeoutSeconds) {
  /**
   * 构造 TaskSettings，保存该组件运行时使用的依赖或初始参数。
   *
   * @param namespace 任务或对象使用的命名空间，用来区分不同部署实例的数据
   * @param role 进程角色；web 仅接收请求，worker 消费后台任务，all 兼具两者
   * @param leaseSeconds 单次任务执行租约的有效期，单位为秒
   * @param maxPending 允许排队、运行或等待重试的任务数量上限
   * @param maxAttempts 单个任务可尝试执行的次数上限
   * @param timeoutSeconds 单个任务允许执行的总时长上限，单位为秒
   */
  public TaskSettings {
    if (!namespace.matches("pdf-workbench[.a-z0-9-]{1,160}")
        || !java.util.Set.of("web", "worker", "all").contains(role)
        || leaseSeconds < 2
        || maxPending < 2
        || maxPending > 10000
        || maxAttempts < 1
        || maxAttempts > 10
        || timeoutSeconds < leaseSeconds
        || timeoutSeconds > 7200) throw new IllegalArgumentException("Invalid task configuration");
  }

  /**
   * 判断当前实例是否运行后台消费者；web 角色只接收请求，不消费任务。
   *
   * @return 布尔判断结果；true 表示当前条件成立
   */
  public boolean consumes() {
    return !role.equals("web");
  }

  /**
   * 将当前部署使用的命名空间与消息路由拼接为队列名称。
   *
   * @param route 本次任务使用的消息路由名
   * @return 本次操作得到的 String
   */
  public String queue(String route) {
    return namespace + "." + route;
  }
}
