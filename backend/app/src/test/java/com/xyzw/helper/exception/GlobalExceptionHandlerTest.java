package com.xyzw.helper.exception;

import com.xyzw.helper.common.ApiResponse;
import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.common.RequestIdFilter;
import jakarta.validation.Valid;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 仅验证 Web 异常边界，不启动数据库、Redis 或应用上下文。 */
class GlobalExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestIdFilter()).build();
    }

    @Test
    void businessFailurePreservesHttpStatusAndRequestId() throws Exception {
        mvc.perform(get("/test/business").header("X-Request-Id", "upstream-123"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"))
                .andExpect(jsonPath("$.requestId").value("upstream-123"))
                .andExpect(header().string("X-Request-Id", "upstream-123"));
    }

    @Test
    void malformedJsonReturns400WithoutEchoingInput() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{password:private-value}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(content().string(not(containsString("private-value"))));
    }

    @Test
    void missingBodyReturns400() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void missingQueryParameterReturns400() throws Exception {
        mvc.perform(get("/test/value"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void missingRequiredHeaderReturns400() throws Exception {
        mvc.perform(get("/test/header"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void invalidParameterTypeReturns400WithoutEchoingValue() throws Exception {
        mvc.perform(get("/test/value").param("count", "private-value"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(content().string(not(containsString("private-value"))));
    }

    @Test
    void invalidDtoReturns422() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("name: 不能为空"));
    }

    @Test
    void invalidMethodParameterReturns422() throws Exception {
        mvc.perform(get("/test/value").param("count", "0"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void invalidReturnValueIsServerError() throws Exception {
        mvc.perform(get("/test/invalid-result"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    void serviceConstraintViolationReturns422() throws Exception {
        mvc.perform(get("/test/constraint"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void methodNotAllowedPreservesAllowHeader() throws Exception {
        mvc.perform(post("/test/value"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("GET")))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void unsupportedContentTypeReturns415() throws Exception {
        mvc.perform(post("/test/body").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void unsupportedResponseTypeReturns406() throws Exception {
        mvc.perform(get("/test/value").param("count", "1").accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable())
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"));
    }

    @Test
    void unknownRouteReturns404() throws Exception {
        mvc.perform(get("/test/unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unexpectedExceptionDoesNotExposeImplementationDetails() throws Exception {
        mvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("internal-only-detail"))));
    }

    @Test
    void clientDisconnectIsNotReportedAsServerErrorOrRewrittenAsJson() throws Exception {
        mvc.perform(get("/test/disconnected").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @RestController
    static class TestController {
        @GetMapping("/test/business")
        public void business() {
            throw new BusinessException(ErrorCode.USERNAME_TAKEN);
        }

        @PostMapping(value = "/test/body", consumes = MediaType.APPLICATION_JSON_VALUE)
        public ApiResponse<String> body(@Valid @RequestBody TestPayload payload) {
            return ApiResponse.ok(payload.name());
        }

        @GetMapping(value = "/test/value", produces = MediaType.APPLICATION_JSON_VALUE)
        public ApiResponse<Integer> value(@RequestParam("count") @Min(1) int count) {
            return ApiResponse.ok(count);
        }

        @GetMapping("/test/header")
        public ApiResponse<String> header(@RequestHeader("X-Test") String value) {
            return ApiResponse.ok(value);
        }

        @GetMapping("/test/invalid-result")
        @Min(1)
        public int invalidResult() {
            return 0;
        }

        @GetMapping("/test/constraint")
        public void constraint() {
            throw new ConstraintViolationException(Set.of());
        }

        @GetMapping("/test/unexpected")
        public void unexpected() {
            throw new IllegalStateException("internal-only-detail");
        }

        @GetMapping("/test/disconnected")
        public void disconnected() throws AsyncRequestNotUsableException {
            throw new AsyncRequestNotUsableException("Servlet container error notification for disconnected client");
        }
    }

    public record TestPayload(@NotBlank(message = "不能为空") String name) {
    }
}
