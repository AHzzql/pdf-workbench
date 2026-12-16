package cn.edu.pdfworkbench.tasks;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.*;
import org.springframework.stereotype.Component;

/**
 * 负责把待发事件发送到消息代理，并结合确认与退回结果判断路由是否成功。
 */
@Component
public class TaskBroker {
  /**
   * 承载 投递 的结构化数据，字段由构造参数定义。
   */
  public record Delivery(String taskId, long version) {}

  private final RabbitTemplate template;
  private final AmqpAdmin admin;
  private final TaskSettings settings;
  private final ObjectMapper json;
  private volatile boolean initialized;

  /**
   * 构造 TaskBroker，保存该组件运行时使用的依赖或初始参数。
   *
   * @param template 传入的 RabbitTemplate 类型参数 template
   * @param admin 传入的 AmqpAdmin 类型参数 admin
   * @param settings 当前组件的配置对象
   * @param json 用于对象与 JSON 相互转换的映射器
   */
  public TaskBroker(
      RabbitTemplate template, AmqpAdmin admin, TaskSettings settings, ObjectMapper json) {
    this.template = template;
    this.admin = admin;
    this.settings = settings;
    this.json = json;
    template.setMandatory(true);
  }

  /**
   * 处理 任务消息代理 中的 initialize 操作。
   */
  public synchronized void initialize() {
    if (!initialized) {
      admin.initialize();
      initialized = true;
    }
  }

  /**
   * 发送时用事件编号与租约关联确认，只有代理确认且未退回才算成功。
   *
   * @param event 本次处理使用的事件
   * @throws Exception 操作无法完成并将异常交给上层处理
   */
  public void publish(TaskStore.Event event) throws Exception {
    initialize();
    var properties = new MessageProperties();
    properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
    properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
    properties.setMessageId(Long.toString(event.id()));
    // 同一发件箱事件重发时会换租约。交换机确认接收后，还要检查消息有没有因无法路由而被退回。
    var confirmation = new CorrelationData(event.id() + ":" + event.lease());
    try {
      template.send(
          settings.namespace(),
          event.route(),
          new Message(
              json.writeValueAsBytes(new Delivery(event.task(), event.version())), properties),
          confirmation);
      if (!confirmation.getFuture().get(5, TimeUnit.SECONDS).isAck()
          || confirmation.getReturned() != null)
        throw new IllegalStateException("TASK_DELIVERY_UNCONFIRMED");
    } catch (Exception e) {
      initialized = false;
      throw e;
    }
  }

  /**
   * 封装 Topology 的状态与操作，供所属模块复用。
   */
  @Configuration(proxyBeanMethods = false)
  public static class Topology {
    /**
     * 任务Topology。
     *
     * @param settings 当前组件的配置对象
     * @return 本次操作得到的 Declarables
     */
    @Bean
    Declarables taskTopology(TaskSettings settings) {
      var declarations = new ArrayList<Declarable>();
      var exchange = new DirectExchange(settings.namespace(), true, false);
      declarations.add(exchange);
      for (String route : List.of("reading", "index", "cleanup", "dead")) {
        var builder =
            QueueBuilder.durable(settings.queue(route))
                .quorum()
                .maxLength(settings.maxPending())
                .maxLengthBytes(settings.maxPending() * 256)
                .overflow(QueueBuilder.Overflow.rejectPublish);
        if (!route.equals("dead"))
          builder
              .deadLetterExchange(settings.namespace())
              .deadLetterRoutingKey("dead")
              .deliveryLimit(5);
        var queue = builder.build();
        declarations.add(queue);
        declarations.add(BindingBuilder.bind(queue).to(exchange).with(route));
      }
      return new Declarables(declarations);
    }
  }
}
