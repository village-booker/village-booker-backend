package com.villagebooker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

// app.booking.*:
// - how long a booking may stay in a status that expires (spec 8): expiresAt = now + timeout
// - maxMonthsAhead: how far ahead a stay can be booked, a tour date created or nights blocked
// - maxPendingRequests: requests one guest may have waiting for hosts at once (they hold dates and places for 24h)
@ConfigurationProperties(prefix = "app.booking")
public record BookingProperties(Duration ownerApprovalTimeout, Duration paymentTimeout, int maxMonthsAhead,
                                int maxPendingRequests) {
}
