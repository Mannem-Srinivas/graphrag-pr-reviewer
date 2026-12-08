package com.graphrag.reviewer.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ThreadPoolExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

class AsyncConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AsyncProperties.class)
    static class Properties {
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WebMvcAutoConfiguration.class, TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(Properties.class, AsyncConfig.class)
            .withPropertyValues(
                    "app.async.indexing.core-size=1", "app.async.indexing.max-size=1", "app.async.indexing.queue-capacity=1",
                    "app.async.review.core-size=1", "app.async.review.max-size=1", "app.async.review.queue-capacity=1",
                    "app.async.web.core-size=2", "app.async.web.max-size=3", "app.async.web.queue-capacity=4");

    @Test
    void streamedMvcResponsesUseTheBoundedExecutorNotSimpleAsyncTaskExecutor() {
        runner.run(context -> {
            Object executor = ReflectionTestUtils.getField(context.getBean(RequestMappingHandlerAdapter.class), "taskExecutor");
            assertThat(executor)
                    .isNotInstanceOf(SimpleAsyncTaskExecutor.class)
                    .isSameAs(context.getBean(AsyncConfig.MVC_ASYNC_EXECUTOR));

            ThreadPoolTaskExecutor pool = (ThreadPoolTaskExecutor) executor;
            assertThat(pool.getMaxPoolSize()).isEqualTo(3);
            assertThat(pool.getQueueCapacity()).isEqualTo(4);
            assertThat(pool.getThreadPoolExecutor().getRejectedExecutionHandler())
                    .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
        });
    }
}
