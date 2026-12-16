package cn.edu.pdfworkbench.config;

import java.util.List;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 封装 会话Boundary配置 的状态与操作，供所属模块复用。
 */
@Configuration(proxyBeanMethods = false)
public class SessionBoundaryConfig {
  /**
   * 会话消息路由注册。
   *
   * @return 本次操作得到的 BeanPostProcessor
   */
  @Bean
  static BeanPostProcessor sessionRouteRegistration() {
    return new BeanPostProcessor() {
      /**
       * post进程之前Initialization。
       *
       * @param bean 传入的 Object 类型参数 bean
       * @param name 传入的 String 类型参数 name
       * @return 本次操作得到的 Object
       */
      @Override
      public Object postProcessBeforeInitialization(Object bean, String name) {
        if (name.equals("sessionRepositoryFilterRegistration")
            && bean instanceof DelegatingFilterProxyRegistrationBean registration) {
          // Spring MVC also inspects sessions on stateless requests; keep Redis outside that path.
          registration.setUrlPatterns(List.of("/api/v1/account/*", "/api/v1/pdf/ai/*"));
        }
        return bean;
      }
    };
  }
}
