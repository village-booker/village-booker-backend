package com.villagebooker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

// app.pricing.*: children are guests aged 0..childMaxAge (older ones are adults). Up to freeChildMaxAge a child
// pays nothing, older children pay childPricePercentage of an adult (same for every listing).
@ConfigurationProperties(prefix = "app.pricing")
public record PricingProperties(int freeChildMaxAge, int childMaxAge, BigDecimal childPricePercentage) {
}
