package com.xyzw.helper.security;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.common.RequestIds;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class SecurityResponsesTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SecurityResponses responses = new SecurityResponses(mapper);

    @Test
    void serializesQuotesBackslashesAndControlCharactersAsValidJson() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String id = "review\"probe\\line\nnext";
        String message = "quoted \"message\"\nnext";
        request.setAttribute(RequestIds.ATTRIBUTE, id);
        MockHttpServletResponse response = new MockHttpServletResponse();
        responses.write(request, response, ErrorCode.AUTH_UNAUTHENTICATED, message);
        var json = mapper.readTree(response.getContentAsString());
        assertEquals(401, response.getStatus());
        assertEquals(id, json.get("requestId").asString());
        assertEquals(message, json.get("message").asString());
        assertTrue(json.get("data").isNull());
    }

    @Test
    void authenticationEntryPointReturns401Contract() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestIds.ATTRIBUTE, "req_test");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AuthEntryPoint(responses).commence(request, response,
                new InsufficientAuthenticationException("internal detail"));
        var json = mapper.readTree(response.getContentAsString());
        assertEquals(401, response.getStatus());
        assertEquals("AUTH_UNAUTHENTICATED", json.get("code").asString());
        assertEquals("req_test", json.get("requestId").asString());
        assertFalse(response.getContentAsString().contains("internal detail"));
    }

    @Test
    void csrfFailureReturnsSpecific403Code() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RestAccessDeniedHandler(responses).handle(new MockHttpServletRequest(), response,
                new MissingCsrfTokenException(null));
        assertEquals(403, response.getStatus());
        assertEquals("AUTH_CSRF_INVALID", mapper.readTree(response.getContentAsString()).get("code").asString());
    }

    @Test
    void ordinaryDenialReturnsForbiddenCode() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new RestAccessDeniedHandler(responses).handle(new MockHttpServletRequest(), response,
                new AccessDeniedException("internal detail"));
        assertEquals(403, response.getStatus());
        assertEquals("AUTH_FORBIDDEN", mapper.readTree(response.getContentAsString()).get("code").asString());
    }
}
