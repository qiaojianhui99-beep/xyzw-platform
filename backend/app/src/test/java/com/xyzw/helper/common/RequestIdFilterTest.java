package com.xyzw.helper.common;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class RequestIdFilterTest {

    @Test
    void preservesSafeUpstreamIdAndClearsMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "gateway-123.abc_test");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RequestIdFilter().doFilter(request, response, (req, res) -> {
            assertEquals("gateway-123.abc_test", req.getAttribute(RequestIds.ATTRIBUTE));
            assertEquals("gateway-123.abc_test", MDC.get("requestId"));
        });
        assertEquals("gateway-123.abc_test", response.getHeader(RequestIdFilter.HEADER));
        assertNull(MDC.get("requestId"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "bad\"id", "bad\nid", "中文"})
    void replacesMissingOrUnsafeIds(String incoming) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (incoming != null) {
            request.addHeader(RequestIdFilter.HEADER, incoming);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RequestIdFilter().doFilter(request, response, (req, res) -> {});
        String id = response.getHeader(RequestIdFilter.HEADER);
        assertNotNull(id);
        assertTrue(id.matches("req_[a-f0-9]{32}"));
        assertEquals(id, request.getAttribute(RequestIds.ATTRIBUTE));
    }

    @Test
    void replacesOversizedIds() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "a".repeat(129));
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RequestIdFilter().doFilter(request, response, (req, res) -> {});
        assertTrue(response.getHeader(RequestIdFilter.HEADER).startsWith("req_"));
    }

    @Test
    void clearsMdcEvenWhenDownstreamFails() {
        assertThrows(ServletException.class, () -> new RequestIdFilter().doFilter(
                new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) -> {
                    throw new ServletException("test failure");
                }));
        assertNull(MDC.get("requestId"));
    }
}
