package com.villagebooker.dto.listing;

import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.enums.listing.ListingType;
import com.villagebooker.model.Accommodation;
import com.villagebooker.model.Listing;
import com.villagebooker.model.Tour;

import java.math.BigDecimal;

// One row of a listing list. price = priceForMinGuests (ACCOMMODATION, per night, the lowest) or pricePerPerson (TOUR).
public record ListingSummaryResponse(
        Long id,
        ListingType type,
        ListingStatus status,
        String name,
        String place,
        Integer minGuests,
        Integer maxGuests,
        BigDecimal price,
        BigDecimal rating,
        Integer reviewCount,
        String mainImageUrl
) {

    public static ListingSummaryResponse from(Listing listing, String mainImageUrl) {
        ListingType type;
        BigDecimal price;
        switch (listing) {
            case Accommodation a -> {
                type = ListingType.ACCOMMODATION;
                price = a.getPriceForMinGuests();
            }
            case Tour t -> {
                type = ListingType.TOUR;
                price = t.getPricePerPerson();
            }
            default -> throw new IllegalStateException("Unknown listing type: " + listing.getClass());
        }
        return new ListingSummaryResponse(listing.getId(), type, listing.getStatus(), listing.getName(),
                listing.getPlace(), listing.getMinGuests(), listing.getMaxGuests(),
                price, listing.getRating(), listing.getReviewCount(), mainImageUrl);
    }
}
