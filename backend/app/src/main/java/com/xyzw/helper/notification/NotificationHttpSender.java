package com.xyzw.helper.notification;

import java.net.URI;

/** 可替换的 Webhook 发送器；实现禁止跟随重定向并限制超时。 */
public interface NotificationHttpSender {

    DeliveryResult send(URI uri, String jsonBody);

    record DeliveryResult(boolean success, boolean retryable, int statusCode, String errorSummary) {
        public static DeliveryResult ok(int statusCode) {
            return new DeliveryResult(true, false, statusCode, null);
        }

        public static DeliveryResult failure(boolean retryable, int statusCode, String errorSummary) {
            return new DeliveryResult(false, retryable, statusCode, errorSummary);
        }
    }
}
