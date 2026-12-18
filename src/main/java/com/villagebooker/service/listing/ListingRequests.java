package com.villagebooker.service.listing;

import com.villagebooker.common.exception.BadRequestException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.dto.listing.AccommodationRequest;
import com.villagebooker.dto.listing.ListingRequest;
import com.villagebooker.dto.listing.TourRequest;
import com.villagebooker.enums.payment.PaymentMethod;
import com.villagebooker.model.Accommodation;
import com.villagebooker.model.Listing;
import com.villagebooker.model.Tour;

import java.math.BigDecimal;

// Business rules and request -> entity copying shared by creating, editing and change requests of listings.
// Single-field limits are Bean Validation on the request; these rules span several fields.
final class ListingRequests {

    private ListingRequests() {
    }

    static void check(AccommodationRequest request) {
        checkCommon(request);
        int comparison = request.priceForMaxGuests().compareTo(request.priceForMinGuests());
        if (comparison < 0 || (comparison != 0 && request.minGuests().equals(request.maxGuests()))) {
            throw new BadRequestException(ErrorCode.GUEST_PRICES_INVALID,
                    "priceForMaxGuests must not be lower than priceForMinGuests, and both are the same when "
                            + "minGuests equals maxGuests.");
        }
    }

    static void check(TourRequest request) {
        checkCommon(request);
        if (request.durationDays() == 1 && request.durationHours() == null) {
            throw new BadRequestException(ErrorCode.TOUR_DURATION_HOURS_REQUIRED,
                    "A one-day tour needs durationHours.");
        }
        if (request.durationDays() > 1 && request.durationHours() != null) {
            throw new BadRequestException(ErrorCode.TOUR_DURATION_HOURS_NOT_ALLOWED,
                    "durationHours is only used for a one-day tour.");
        }
    }

    static void copy(AccommodationRequest request, Accommodation accommodation) {
        copyCommon(request, accommodation);
        accommodation.setPriceForMinGuests(request.priceForMinGuests());
        accommodation.setPriceForMaxGuests(request.priceForMaxGuests());
        accommodation.setDoubleBedCount(request.doubleBedCount());
        accommodation.setSingleBedCount(request.singleBedCount());
        accommodation.setRoomCount(request.roomCount());
    }

    static void copy(TourRequest request, Tour tour) {
        copyCommon(request, tour);
        tour.setDurationDays(request.durationDays());
        tour.setDurationHours(request.durationHours());
        tour.setDifficulty(request.difficulty());
        tour.setPricePerPerson(request.pricePerPerson());
        tour.setChildrenAllowed(request.childrenAllowed() == null || request.childrenAllowed());
    }

    private static void checkCommon(ListingRequest request) {
        if (request.minGuests() > request.maxGuests()) {
            throw new BadRequestException(ErrorCode.GUEST_RANGE_INVALID, "minGuests must not be greater than maxGuests.");
        }

        // cancellation terms must match the policy (refund table in spec section 3)
        switch (request.cancellationPolicy()) {
            // free until N days before arrival, nothing afterwards
            case FREE -> {
                if (request.freeCancellationDays() == null) {
                    throw new BadRequestException(ErrorCode.FREE_CANCELLATION_DAYS_REQUIRED,
                            "FREE cancellation policy needs freeCancellationDays.");
                }
                forbidRefundPercentage(request);
            }
            // free until N days before arrival (optional), refundPercentage afterwards
            case PARTIAL -> {
                if (request.refundPercentage() == null) {
                    throw new BadRequestException(ErrorCode.REFUND_PERCENTAGE_REQUIRED,
                            "PARTIAL cancellation policy needs refundPercentage.");
                }
            }
            // no refund at all
            case NON_REFUNDABLE -> {
                if (request.freeCancellationDays() != null) {
                    throw new BadRequestException(ErrorCode.FREE_CANCELLATION_DAYS_NOT_ALLOWED,
                            "NON_REFUNDABLE cancellation policy has no free cancellation period.");
                }
                forbidRefundPercentage(request);
            }
        }

        // a deposit is paid online, so it makes no sense when everything is paid on site
        if (request.paymentMethod() == PaymentMethod.ON_SITE
                && request.depositPercentage() != null
                && request.depositPercentage().compareTo(BigDecimal.ZERO) > 0) {
            throw new BadRequestException(ErrorCode.DEPOSIT_NOT_ALLOWED_FOR_ON_SITE,
                    "A deposit needs ONLINE or COMBINED payment method.");
        }
    }

    private static void forbidRefundPercentage(ListingRequest request) {
        if (request.refundPercentage() != null) {
            throw new BadRequestException(ErrorCode.REFUND_PERCENTAGE_NOT_ALLOWED,
                    "refundPercentage is only used with PARTIAL cancellation policy.");
        }
    }

    private static void copyCommon(ListingRequest request, Listing listing) {
        listing.setName(request.name().trim());
        listing.setDescription(blankToNull(request.description()));
        listing.setMinGuests(request.minGuests());
        listing.setMaxGuests(request.maxGuests());
        listing.setAddress(blankToNull(request.address()));
        listing.setPlace(request.place().trim());
        listing.setMunicipality(request.municipality().trim());
        listing.setLatitude(request.latitude());
        listing.setLongitude(request.longitude());
        listing.setCancellationPolicy(request.cancellationPolicy());
        listing.setPaymentMethod(request.paymentMethod());
        listing.setDepositPercentage(request.depositPercentage());
        listing.setFreeCancellationDays(request.freeCancellationDays());
        listing.setRefundPercentage(request.refundPercentage());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
