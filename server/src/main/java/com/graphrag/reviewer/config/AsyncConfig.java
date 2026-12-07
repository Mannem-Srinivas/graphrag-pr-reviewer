package com.graphrag.reviewer.config;

import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Two bounded executors: one for repository indexing, one for PR reviews.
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
 * <p>The MDC is copied onto worker threads so log lines keep the correlation id of the request that
 * submitted the work; workers then replace it with the job's or delivery's own id.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {

    public static final String INDEXING_EXECUTOR = "indexingExecutor";
    public static final String REVIEW_EXECUTOR = "reviewExecutor";

    @Bean(INDEXING_EXECUTOR)
    ThreadPoolTaskExecutor indexingExecutor(AsyncProperties properties) {
        return executor("index-", properties.indexing());
    }

    @Bean(REVIEW_EXECUTOR)
    ThreadPoolTaskExecutor reviewExecutor(AsyncProperties properties) {
        return executor("review-", properties.review());
    }

    private static ThreadPoolTaskExecutor executor(String prefix, AsyncProperties.Pool pool) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix(prefix);
        executor.setCorePoolSize(pool.coreSize());
        executor.setMaxPoolSize(Math.max(pool.coreSize(), pool.maxSize()));
        executor.setQueueCapacity(pool.queueCapacity());
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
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
