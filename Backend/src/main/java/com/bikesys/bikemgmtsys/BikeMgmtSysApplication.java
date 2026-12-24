package com.bikesys.bikemgmtsys;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用启动类。
 * <p>
 * {@code @EnableScheduling} 为物联网设备离线巡检（{@code IotOfflineScheduler}）
 * 提供调度能力。该任务带有 {@code @ConditionalOnProperty(iot.mqtt.enabled=true)}，
 * 未启用 MQTT 时不会创建 Bean，因此开启调度本身不产生任何后台副作用。
 */
@SpringBootApplication
@EnableScheduling
public class BikeMgmtSysApplication {

    public static void main(String[] args) {
        SpringApplication.run(BikeMgmtSysApplication.class, args);
    }
}