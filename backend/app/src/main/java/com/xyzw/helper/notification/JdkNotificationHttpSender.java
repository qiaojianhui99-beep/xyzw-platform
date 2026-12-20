package com.xyzw.helper.notification;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** JDK HttpClient 默认发送器：POST JSON、5 秒超时、禁止重定向；错误摘要永不包含响应体或 URL。 */
@Component
public class JdkNotificationHttpSender implements NotificationHttpSender {

    private final HttpClient httpClient;
    private final Duration requestTimeout;

    public JdkNotificationHttpSender(NotificationProperties properties) {
        this.requestTimeout = properties.getRequestTimeout();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public DeliveryResult send(URI uri, String jsonBody) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(uri)
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("User-Agent", "xyzw-helper-notifier/1.0")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            return DeliveryResult.failure(false, 0, "invalid_request");
        }
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return DeliveryResult.ok(status);
            }
            boolean retryable = status == 429 || status >= 500;
            return DeliveryResult.failure(retryable, status, "http_" + status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DeliveryResult.failure(true, 0, "interrupted");
        } catch (IOException | RuntimeException e) {
            return DeliveryResult.failure(true, 0, "io_error");
        }
    }
}
