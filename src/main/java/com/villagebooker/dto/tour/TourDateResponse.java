package com.villagebooker.dto.tour;

import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.TourDate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

// closed interval [startDate, endDate]; endTime only for a one-day tour (startTime + durationHours).
// minGuests / maxGuests are the date's own (the tour's values when the date was created).
// status OPEN = the minimum is decided at minGuestsDeadline; CONFIRMED / FULL after confirmedAt = the tour takes place.
public record TourDateResponse(
        Long id,
        LocalDate startDate,
        LocalTime startTime,
        LocalDate endDate,
        LocalTime endTime,
        Integer durationHours,
        TourDateStatus status,
        Integer minGuests,
        Integer maxGuests,
        Integer bookedCount,
        Integer freePlaces,
        Instant minGuestsDeadline,
        Instant confirmedAt
) {

    public static TourDateResponse from(TourDate date) {
        return new TourDateResponse(date.getId(), date.getStartDate(), date.getStartTime(), date.getEndDate(),
                date.getEndTime(), date.getDurationHours(), date.getStatus(), date.getMinGuests(), date.getMaxGuests(),
                date.getBookedCount(), date.getFreePlaces(), date.getMinGuestsDeadline(), date.getConfirmedAt());
    }
}
