package com.graphrag.reviewer.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void prefersGitHubDeliveryIdAndExposesItDuringTheRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.GITHUB_DELIVERY_HEADER, "72d3162e-cc78-11e3-81ab-4c9367dc0958");
        request.addHeader(CorrelationIdFilter.CORRELATION_HEADER, "other-id");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenInChain = new AtomicReference<>();

        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seenInChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));
            }
        });

        assertThat(seenInChain.get()).isEqualTo("72d3162e-cc78-11e3-81ab-4c9367dc0958");
        assertThat(response.getHeader(CorrelationIdFilter.CORRELATION_HEADER))
                .isEqualTo("72d3162e-cc78-11e3-81ab-4c9367dc0958");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void usesClientCorrelationIdWhenNoDeliveryHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.CORRELATION_HEADER, "client-req_42");

        assertThat(CorrelationIdFilter.resolveCorrelationId(request)).isEqualTo("client-req_42");
    }

    @Test
    void rejectsUnsafeHeaderValuesToPreventLogInjection() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.CORRELATION_HEADER, "abc\nFAKE LOG LINE");

        String id = CorrelationIdFilter.resolveCorrelationId(request);

        assertThat(id).isNotEqualTo("abc\nFAKE LOG LINE").matches("[0-9a-f-]{36}");
    }

    @Test
    void generatesIdWhenNoHeaderPresent() {
        String id = CorrelationIdFilter.resolveCorrelationId(new MockHttpServletRequest());

        assertThat(id).matches("[0-9a-f-]{36}");
    }
}
