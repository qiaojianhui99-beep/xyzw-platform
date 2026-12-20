package com.xyzw.helper.task;

import org.junit.jupiter.api.Test;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
/** SSE 客户端断连属于正常生命周期，收尾时不得把二次异常抛给全局异常处理器。 */
class TaskRunEventStreamServiceTest {

    @Test
    void completeQuietlySwallowsResponseNotUsableOnDisconnectedClient() {
        // Spring 在异步响应已不可用时以 sneaky throw 抛出 IOException 子类，复现同样的运行时行为。
        SseEmitter emitter = new SseEmitter(0L) {
            @Override
            public void complete() {
                TaskRunEventStreamServiceTest.<RuntimeException>sneakyThrow(
                        new AsyncRequestNotUsableException("Response not usable after response errors."));
            }
        };

        assertDoesNotThrow(() -> TaskRunEventStreamService.completeQuietly(emitter));
    }

    @Test
    void completeQuietlySwallowsRuntimeExceptionFromAlreadyClosedEmitter() {
        SseEmitter emitter = new SseEmitter(0L) {
            @Override
            public void complete() {
                throw new IllegalStateException("ResponseBodyEmitter has already completed");
            }
        };

        assertDoesNotThrow(() -> TaskRunEventStreamService.completeQuietly(emitter));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable error) throws T {
        throw (T) error;
    }
}
