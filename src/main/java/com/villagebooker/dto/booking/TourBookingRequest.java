package com.villagebooker.dto.booking;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

// the guest joins a tour date; dates and the tour come from it (spec 5.1)
public record TourBookingRequest(
        @NotNull Long tourDateId,
        @NotNull @Min(1) @Max(1000) Integer adults,
        // age of each child (0..app.pricing.child-max-age); empty or left out = no children
        @Size(max = 1000) List<@NotNull @Min(0) Integer> childAges,
        @Size(max = 255) String note
) {
}
