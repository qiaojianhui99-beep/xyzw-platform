package com.xyzw.helper.integration.game;

import com.xyzw.helper.metrics.XyzwMetrics;

import java.time.Duration;
import java.util.Map;

/**
 * 游戏会话命令耗时/错误指标装饰器：只记录固定标签（command/outcome/error_code），
 * 不改变任何发送、超时或 UNKNOWN 语义。
 */
final class MeteredGameSession implements GameSession {

    private final GameSession delegate;
    private final XyzwMetrics metrics;

    MeteredGameSession(GameSession delegate, XyzwMetrics metrics) {
        this.delegate = delegate;
        this.metrics = metrics;
    }

    @Override
    public GameCommandResult send(String cmd, Map<String, Object> params, Duration timeout) {
        long startedNanos = System.nanoTime();
        try {
            GameCommandResult result = delegate.send(cmd, params, timeout);
            metrics.recordCommand(cmd, "success", System.nanoTime() - startedNanos);
            return result;
        } catch (GameCommandUncertainException e) {
            metrics.recordCommand(cmd, "uncertain", System.nanoTime() - startedNanos);
            metrics.recordCommandError(cmd, null);
            throw e;
        } catch (GameCommandFailedException e) {
            Integer code = e.serverCode();
            metrics.recordCommand(cmd, code != null ? "business_error" : "transport_error",
                    System.nanoTime() - startedNanos);
            metrics.recordCommandError(cmd, code);
            throw e;
        } catch (RuntimeException e) {
            metrics.recordCommand(cmd, "transport_error", System.nanoTime() - startedNanos);
            metrics.recordCommandError(cmd, null);
            throw e;
        }
    }

    @Override
    public long serverTime() {
        return delegate.serverTime();
    }

    @Override
    public long currentAck() {
        return delegate.currentAck();
    }

    @Override
    public boolean isOpen() {
        return delegate.isOpen();
    }

    @Override
    public void onFatalClose(Runnable listener) {
        delegate.onFatalClose(listener);
    }

    @Override
    public boolean isFatalCloseDetected() {
        return delegate.isFatalCloseDetected();
    }

    @Override
    public String maskedEndpoint() {
        return delegate.maskedEndpoint();
    }

    @Override
    public void close() {
        delegate.close();
    }
}
