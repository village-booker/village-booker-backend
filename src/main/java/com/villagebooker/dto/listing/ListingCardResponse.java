package com.villagebooker.dto.listing;

import com.villagebooker.enums.listing.ListingType;

import java.math.BigDecimal;

// One result of the public search.
// price: accommodation = one night for the searched group (two adults when the search names nobody), tour = per
// adult; totalPrice only when the search had enough data (accommodation: dates; tour: adults / childAges),
// see ListingPrices.
public record ListingCardResponse(
        Long id,
        ListingType type,
        String name,
        String place,
        String municipality,
        Integer minGuests,
        Integer maxGuests,
        BigDecimal price,
        BigDecimal totalPrice,
        BigDecimal rating,
        Integer reviewCount,
        String mainImageUrl
) {
}
