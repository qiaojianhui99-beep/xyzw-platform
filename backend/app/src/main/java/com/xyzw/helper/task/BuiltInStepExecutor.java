package com.xyzw.helper.task;

import com.xyzw.helper.gameprotocol.Channel;
import com.xyzw.helper.gameprotocol.CommandRegistry;
import com.xyzw.helper.gameprotocol.GameEnvelopeCodec;
import com.xyzw.helper.gameprotocol.GameMessage;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Locale;

/**
 * 内置步骤执行器：
 * - mock / sleep：可选等待后成功（可配置 fail / unknown 标记用于演练）；
 * - protocol：使用 game-protocol 命令注册表构造并 x 通道编码报文，验证协议链路，
 *   只记录命令名与字节数，不输出参数或凭据，也不建立真实游戏连接（真实会话连接另行评估）。
 */
@Component
public class BuiltInStepExecutor implements StepExecutor {

    private static final long MAX_SLEEP_MS = 300_000L;

    @Override
    public String execute(StepContext context, StepDefinition step) {
        if (step.sleepMs() > 0) {
            context.sleep(Math.min(step.sleepMs(), MAX_SLEEP_MS));
        }
        if (step.unknown()) {
            throw new StepUnknownResultException("步骤结果标记为 UNKNOWN");
        }
        if (step.fail()) {
            throw new StepExecutionException("步骤配置为失败");
        }
        String type = step.type() == null ? "mock" : step.type().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "mock", "sleep" -> "mock step completed";
            case "protocol" -> {
                String cmd = step.cmd();
                if (cmd == null || cmd.isBlank()) {
                    throw new StepExecutionException("protocol 步骤缺少 cmd");
                }
                GameMessage message;
                try {
                    message = CommandRegistry.defaults().build(cmd, 0, 0, step.params(), Instant.now());
                    byte[] packet = GameEnvelopeCodec.encode(message.raw(), Channel.X);
                    yield "protocol cmd=" + message.cmd() + " body=" + sizeOf(message.body())
                            + "B packet=" + packet.length + "B";
                } catch (IllegalArgumentException e) {
                    throw new StepExecutionException("协议命令构造失败: " + e.getMessage());
                }
            }
            default -> throw new StepExecutionException("不支持的步骤类型: " + type);
        };
    }

    private static int sizeOf(Object body) {
        if (body instanceof byte[] bytes) {
            return bytes.length;
        }
        return 0;
    }
}
