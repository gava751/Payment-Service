package com.innoboard.paymentservice.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables the asynchronous finalization executor and the scheduled recovery
 * job (stale PENDING re-finalization and unsent event republication).
 */
@Configuration
@EnableAsync
@EnableScheduling
public class AsyncConfig {
}
