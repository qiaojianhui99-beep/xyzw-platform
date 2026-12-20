package com.xyzw.helper.task;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TaskWorkerProperties.class)
public class TaskWorkerConfig {

    @Bean
    public Clock workerClock() {
        return Clock.systemUTC();
    }
}
