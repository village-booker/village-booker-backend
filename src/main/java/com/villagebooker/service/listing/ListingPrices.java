package com.villagebooker.service.listing;

import com.villagebooker.common.exception.BadRequestException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.config.PricingProperties;
import com.villagebooker.model.Accommodation;
import com.villagebooker.model.Tour;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;

// Price formulas of spec 1.3, shared by the search and booking creation.
// A group is measured in price units: an adult is 1, a child over the free age childPricePercentage / 100, a younger
// child 0. Accommodation: the host sets the price per night for minGuests and for maxGuests; in between the price
// grows linearly with the units, below minGuests it is the minGuests price, above maxGuests the maxGuests price.
// Tour: price per person times the units.
@Component
@RequiredArgsConstructor
public class ListingPrices {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final PricingProperties pricing;

    public void checkChildAges(GuestGroup group) {
        for (int age : group.childAges()) {
            if (age < 0 || age > pricing.childMaxAge()) {
                throw new BadRequestException(ErrorCode.CHILD_AGE_INVALID,
                        "A child's age must be between 0 and " + pricing.childMaxAge() + "; older guests are adults.",
                        Map.of("maxAge", pricing.childMaxAge()));
            }
        }
    }

    public BigDecimal priceUnits(GuestGroup group) {
        long payingChildren = group.childAges().stream().filter(age -> age > pricing.freeChildMaxAge()).count();
        BigDecimal childUnit = pricing.childPricePercentage().divide(HUNDRED);
        return BigDecimal.valueOf(group.adults()).add(childUnit.multiply(BigDecimal.valueOf(payingChildren)));
    }

    public BigDecimal accommodationPerNight(Accommodation accommodation, GuestGroup group) {
        return perNight(accommodation.getPriceForMinGuests(), accommodation.getPriceForMaxGuests(),
                accommodation.getMinGuests(), accommodation.getMaxGuests(), priceUnits(group));
    }

    public BigDecimal accommodationTotal(Accommodation accommodation, GuestGroup group, LocalDate arrival,
                                         LocalDate departure) {
        long nights = ChronoUnit.DAYS.between(arrival, departure);
        return accommodationPerNight(accommodation, group).multiply(BigDecimal.valueOf(nights));
    }

    public BigDecimal tourTotal(Tour tour, GuestGroup group) {
        return money(tour.getPricePerPerson().multiply(priceUnits(group)));
    }

    // ListingSearchSpecs repeats this in SQL for the price filter and sorting
    static BigDecimal perNight(BigDecimal priceForMin, BigDecimal priceForMax, int minGuests, int maxGuests,
                               BigDecimal units) {
        if (maxGuests == minGuests || units.compareTo(BigDecimal.valueOf(minGuests)) <= 0) {
            return money(priceForMin);
        }
        if (units.compareTo(BigDecimal.valueOf(maxGuests)) >= 0) {
            return money(priceForMax);
        }
        BigDecimal share = units.subtract(BigDecimal.valueOf(minGuests))
                .divide(BigDecimal.valueOf(maxGuests - minGuests), 10, RoundingMode.HALF_UP);
        return money(priceForMin.add(priceForMax.subtract(priceForMin).multiply(share)));
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
