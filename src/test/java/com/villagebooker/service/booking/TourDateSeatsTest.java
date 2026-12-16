package com.villagebooker.service.booking;

import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.TourDate;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

// spec 5.1 on a tour of 4..10 guests per date
// The minimum is decided by the scheduler at the deadline (confirmedAt); here only the places and FULL.
class TourDateSeatsTest {

    private static final Instant CONFIRMED_AT = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void beforeTheDeadlineADateStaysOpenUntilItIsFull() {
        TourDate date = date(0, TourDateStatus.OPEN, null);

        TourDateSeats.take(date, 4);
        assertDate(date, 4, TourDateStatus.OPEN);
        TourDateSeats.take(date, 6);
        assertDate(date, 10, TourDateStatus.FULL);
    }

    @Test
    void releasingFromAFullDateBeforeTheDeadlineOpensIt() {
        TourDate date = date(10, TourDateStatus.FULL, null);
        TourDateSeats.release(date, 2);
        assertDate(date, 8, TourDateStatus.OPEN);
    }

    @Test
    void aConfirmedDateStaysConfirmedEvenBelowTheMinimum() {
        TourDate date = date(5, TourDateStatus.CONFIRMED, CONFIRMED_AT);
        TourDateSeats.release(date, 4);
        assertDate(date, 1, TourDateStatus.CONFIRMED);

        TourDate full = date(10, TourDateStatus.FULL, CONFIRMED_AT);
        TourDateSeats.release(full, 8);
        assertDate(full, 2, TourDateStatus.CONFIRMED);
        TourDateSeats.take(full, 8);
        assertDate(full, 10, TourDateStatus.FULL);
    }

    @Test
    void releasingKeepsACancelledStatus() {
        TourDate cancelled = date(6, TourDateStatus.CANCELLED, null);
        TourDateSeats.release(cancelled, 6);
        assertDate(cancelled, 0, TourDateStatus.CANCELLED);
    }

    private static TourDate date(int booked, TourDateStatus status, Instant confirmedAt) {
        TourDate date = new TourDate();
        date.setMinGuests(4);
        date.setMaxGuests(10);
        date.setBookedCount(booked);
        date.setStatus(status);
        date.setConfirmedAt(confirmedAt);
        return date;
    }

    private static void assertDate(TourDate date, int booked, TourDateStatus status) {
        assertThat(date.getBookedCount()).isEqualTo(booked);
        assertThat(date.getStatus()).isEqualTo(status);
    }
}
