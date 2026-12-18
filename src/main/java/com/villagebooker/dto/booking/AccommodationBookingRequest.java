package com.villagebooker.dto.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

// arrival / departure as the guest picks them (same as the search); the booking stores nights [arrival, departure - 1]
public record AccommodationBookingRequest(
        @NotNull Long listingId,
        @NotNull LocalDate arrival,
        @NotNull LocalDate departure,
        @NotNull @Min(1) @Max(1000) Integer adults,
        // age of each child (0..app.pricing.child-max-age); empty or left out = no children
        @Size(max = 1000) List<@NotNull @Min(0) Integer> childAges,
        @Size(max = 255) String note
) {
}
