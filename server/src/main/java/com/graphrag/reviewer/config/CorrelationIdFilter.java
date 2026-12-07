package com.graphrag.reviewer.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts a correlation id into the logging MDC for the lifetime of every HTTP request.
 *
 * <p>For GitHub webhooks the {@code X-GitHub-Delivery} header is reused as the id, so one log search
 * finds both GitHub's delivery record and every log line it caused. Other callers may send
 * {@code X-Correlation-Id}; otherwise a random UUID is generated. Incoming values are only accepted
 * when they match a short, safe character set, because they are written verbatim into logs and a
 * client-controlled value could otherwise forge log lines (log injection).
 *
 * <p>Asynchronous workers (indexing jobs, review workers) run on other threads and set their own
 * id from the job or delivery they process; MDC does not cross thread boundaries on its own.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "correlationId";
    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String GITHUB_DELIVERY_HEADER = "X-GitHub-Delivery";

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String correlationId = resolveCorrelationId(request);
        MDC.put(MDC_KEY, correlationId);
        response.setHeader(CORRELATION_HEADER, correlationId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    static String resolveCorrelationId(HttpServletRequest request) {
        for (String header : new String[] {GITHUB_DELIVERY_HEADER, CORRELATION_HEADER}) {
            String value = request.getHeader(header);
            if (value != null && SAFE_ID.matcher(value).matches()) {
                return value;
            }
        }
        return UUID.randomUUID().toString();
    }
}
