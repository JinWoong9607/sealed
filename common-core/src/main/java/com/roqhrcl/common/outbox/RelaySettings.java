package com.roqhrcl.common.outbox;

import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("outbox.relay")
public record RelaySettings(@DefaultValue("100") int batchSize,
                            @DefaultValue("30000") long leaseMs,
                            @DefaultValue("1000") long retryInitialMs,
                            @DefaultValue("60000") long retryMaxMs) {
    public RelaySettings {
        if (batchSize < 1 || leaseMs <= 10000) throw new IllegalArgumentException("Invalid batch or lease");
    }
}
