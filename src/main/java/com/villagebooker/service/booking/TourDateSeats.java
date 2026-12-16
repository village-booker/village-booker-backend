package com.villagebooker.service.booking;

import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.TourDate;

// bookedCount and the status it decides (spec 5.1); only under the tour date lock (TourDateRepo.findByIdForUpdate).
// The minimum is not decided here: until the scheduler confirms the date at its deadline (confirmedAt) it stays OPEN,
// or FULL while every place is taken (BookingJobs.settleMinimum).
final class TourDateSeats {

    private TourDateSeats() {
    }

    static void take(TourDate date, int guestCount) {
        date.setBookedCount(date.getBookedCount() + guestCount);
        date.setStatus(statusFor(date));
    }

    // a cancelled or completed date keeps its status
    static void release(TourDate date, int guestCount) {
        date.setBookedCount(date.getBookedCount() - guestCount);
        if (date.getStatus() == TourDateStatus.OPEN || date.getStatus() == TourDateStatus.CONFIRMED
                || date.getStatus() == TourDateStatus.FULL) {
            date.setStatus(statusFor(date));
        }
    }

    // after the deadline a confirmed date stays confirmed even below the minimum: the tour takes place
    private static TourDateStatus statusFor(TourDate date) {
        if (date.getBookedCount() >= date.getMaxGuests()) {
            return TourDateStatus.FULL;
        }
        return date.getConfirmedAt() != null ? TourDateStatus.CONFIRMED : TourDateStatus.OPEN;
    }
}
