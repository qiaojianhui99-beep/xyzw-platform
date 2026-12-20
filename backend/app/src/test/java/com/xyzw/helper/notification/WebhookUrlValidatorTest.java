package com.xyzw.helper.notification;

import com.xyzw.helper.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WebhookUrlValidatorTest {

    @Test
    void productionRejectsHttpAndAllNonPublicTargets() {
        WebhookUrlValidator validator = validator(false);
        assertThrows(BusinessException.class, () -> validator.validate("http://1.1.1.1/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://localhost/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://127.0.0.1/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://10.1.2.3/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://172.16.0.9/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://192.168.1.10/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://169.254.169.254/latest/meta-data"));
        assertThrows(BusinessException.class, () -> validator.validate("https://100.64.0.1/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://[::1]/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://[fc00::1]/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://[fe80::1]/hook"));

        assertEquals("1.1.1.1", validator.validate("https://1.1.1.1/hook?key=secret").getHost());
        assertEquals("8.8.8.8", validator.validate("https://8.8.8.8:8443/hook").getHost());
    }

    @Test
    void localProfileAllowsOnlyLoopbackHttp() {
        WebhookUrlValidator validator = validator(true);
        assertEquals("127.0.0.1", validator.validate("http://127.0.0.1:18080/hook").getHost());
        assertEquals("localhost", validator.validate("http://localhost:18080/hook").getHost());
        assertThrows(BusinessException.class, () -> validator.validate("http://10.0.0.5/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("http://192.168.0.8/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("http://169.254.169.254/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("https://127.0.0.1/hook"));
    }

    @Test
    void rejectsMalformedCredentialsFragmentsAndSchemes() {
        WebhookUrlValidator validator = validator(true);
        assertThrows(BusinessException.class,
                () -> validator.validate("https://user:pass@1.1.1.1/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("ftp://1.1.1.1/hook"));
        assertThrows(BusinessException.class, () -> validator.validate("not-a-url"));
        assertThrows(BusinessException.class, () -> validator.validate("https://1.1.1.1/hook#frag"));
        assertThrows(BusinessException.class, () -> validator.validate("   "));
        assertThrows(BusinessException.class, () -> validator.validate("https://" + "a".repeat(2100)));
    }

    private static WebhookUrlValidator validator(boolean allowLocalHttp) {
        NotificationProperties properties = new NotificationProperties();
        properties.setAllowLocalHttp(allowLocalHttp);
        return new WebhookUrlValidator(properties);
    }
}
