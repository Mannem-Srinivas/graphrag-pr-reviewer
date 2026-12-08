package com.graphrag.reviewer.config;

import java.util.Map;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Bounded executors: one for repository indexing, one for PR reviews, and one Spring MVC uses to write
 * streamed responses.
 *
 * <p><b>Why separate pools.</b> Indexing is long and CPU/IO heavy (parsing, local embedding); reviews
 * are short but latency-sensitive and limited by the free Gemini quota. Sharing a pool would let one
 * large index starve every review behind it.
 *
 * <p><b>Why bounded queues with {@code AbortPolicy}.</b> An unbounded queue hides overload until
 * memory runs out. {@code CallerRunsPolicy} is the usual alternative, but here the caller is an HTTP
 * thread answering GitHub, which times out webhooks after 10 seconds — running a review inline would
 * make GitHub record a failure and redeliver. So a full queue is rejected immediately: the caller
 * catches {@link org.springframework.core.task.TaskRejectedException}, records the job or delivery as
 * failed with a clear reason and answers 503, and GitHub's "Redeliver" (or a new index request)
 * retries it once there is capacity.
 *
 * <p><b>The MVC executor.</b> When a controller returns a {@code Flux} (chat SSE), Spring MVC hands each
 * batch of emitted items to an executor that writes it to the response. Boot would normally reuse its
 * {@code applicationTaskExecutor}, but that bean backs off once the application defines its own
 * executors, so MVC falls back to {@code SimpleAsyncTaskExecutor}, which starts a new, unbounded thread
 * for every batch of tokens. This pool replaces it. Its overflow policy deliberately differs from the
 * other two: {@code CallerRunsPolicy} makes the producing Reactor thread write the tokens itself,
 * which is natural backpressure on one stream, whereas rejecting would cut off an answer that is
 * already half streamed.
 *
 * <p>The MDC is copied onto worker threads so log lines keep the correlation id of the request that
 * submitted the work; workers then replace it with the job's or delivery's own id.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {

    public static final String INDEXING_EXECUTOR = "indexingExecutor";
    public static final String REVIEW_EXECUTOR = "reviewExecutor";
    public static final String MVC_ASYNC_EXECUTOR = "mvcAsyncExecutor";

    @Bean(INDEXING_EXECUTOR)
    ThreadPoolTaskExecutor indexingExecutor(AsyncProperties properties) {
        return executor("index-", properties.indexing(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean(REVIEW_EXECUTOR)
    ThreadPoolTaskExecutor reviewExecutor(AsyncProperties properties) {
        return executor("review-", properties.review(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean(MVC_ASYNC_EXECUTOR)
    ThreadPoolTaskExecutor mvcAsyncExecutor(AsyncProperties properties) {
        return executor("mvc-async-", properties.web(), new ThreadPoolExecutor.CallerRunsPolicy());
    }

    /**
     * Declared here rather than as a {@code WebMvcConfigurer} component, so {@code @WebMvcTest} slices
     * (which pick up configurer components but not this configuration) don't need the executor bean.
     */
    @Bean
    WebMvcConfigurer mvcAsyncSupport(@Qualifier(MVC_ASYNC_EXECUTOR) AsyncTaskExecutor executor) {
        return new WebMvcConfigurer() {
            @Override
            public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
                configurer.setTaskExecutor(executor);
            }
        };
    }

    private static ThreadPoolTaskExecutor executor(String prefix, AsyncProperties.Pool pool,
                                                   RejectedExecutionHandler rejection) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix(prefix);
        executor.setCorePoolSize(pool.coreSize());
        executor.setMaxPoolSize(Math.max(pool.coreSize(), pool.maxSize()));
        executor.setQueueCapacity(pool.queueCapacity());
        executor.setRejectedExecutionHandler(rejection);
        executor.setTaskDecorator(mdcPropagation());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    static TaskDecorator mdcPropagation() {
        return runnable -> {
            Map<String, String> context = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previous = MDC.getCopyOfContextMap();
                if (context == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(context);
                }
                try {
                    runnable.run();
                } finally {
                    if (previous == null) {
                        MDC.clear();
                    } else {
                        MDC.setContextMap(previous);
                    }
                }
            };
        };
    }
}
