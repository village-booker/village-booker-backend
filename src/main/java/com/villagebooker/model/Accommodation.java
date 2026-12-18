package com.villagebooker.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Getter
@Setter
@Table(name = "accommodation", check = {
        @CheckConstraint(name = "chk_accommodation_prices",
                constraint = "price_for_min_guests > 0 AND price_for_max_guests >= price_for_min_guests"),
        @CheckConstraint(name = "chk_accommodation_beds", constraint = "double_bed_count >= 0 AND single_bed_count >= 0"),
        @CheckConstraint(name = "chk_accommodation_room_count", constraint = "room_count >= 1")
})
@AllArgsConstructor
@NoArgsConstructor
@DiscriminatorValue("ACCOMMODATION")
@PrimaryKeyJoinColumn(name = "listing_id")
public class Accommodation extends Listing {

    // price of one night for the whole group, at minGuests and at maxGuests guests (ListingPrices)
    @Column(name = "price_for_min_guests", precision = 19, scale = 2, nullable = false)
    private BigDecimal priceForMinGuests;

    @Column(name = "price_for_max_guests", precision = 19, scale = 2, nullable = false)
    private BigDecimal priceForMaxGuests;

    @Column(name = "double_bed_count", nullable = false)
    private Integer doubleBedCount;

    @Column(name = "single_bed_count", nullable = false)
    private Integer singleBedCount;

    @Column(name = "room_count", nullable = false)
    private Integer roomCount;
}
