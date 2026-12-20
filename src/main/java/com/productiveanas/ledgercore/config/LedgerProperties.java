package com.productiveanas.ledgercore.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ledgercore")
public record LedgerProperties(
        Security security,
        Institution institution
) {
    public record Security(String writerApiKey, String auditorApiKey) {}
    public record Institution(String bic, String name) {}
}
