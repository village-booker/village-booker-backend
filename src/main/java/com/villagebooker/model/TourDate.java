package com.villagebooker.model;

import com.villagebooker.enums.tour.TourDateStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

@Entity
@Getter
@Setter
@Table(name = "tour_date",
        indexes = {
                @Index(name = "idx_tour_date_tour_start", columnList = "tour_id, start_date")
        },
        check = {
                @CheckConstraint(name = "chk_tour_date_dates", constraint = "start_date <= end_date"),
                @CheckConstraint(name = "chk_tour_date_booked_count", constraint = "booked_count >= 0"),
                @CheckConstraint(name = "chk_tour_date_guests", constraint = "min_guests > 0 AND min_guests <= max_guests")
        })
@AllArgsConstructor
@NoArgsConstructor
public class TourDate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    // closed interval [startDate, endDate]: endDate = startDate + tour.durationDays - 1 (last day of the tour)
    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    // Snapshot of the tour when the date was created: a later change request changes only new dates (team decision)
    @Column(name = "min_guests", nullable = false)
    private Integer minGuests;

    @Column(name = "max_guests", nullable = false)
    private Integer maxGuests;

    // one-day tour only, as on Tour
    @Column(name = "duration_hours")
    private Integer durationHours;

    @Column(name = "booked_count", nullable = false)
    private Integer bookedCount = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TourDateStatus status = TourDateStatus.OPEN;

    // if bookedCount < tour.minGuests at this moment, the tour date is cancelled
    @Column(name = "min_guests_deadline", nullable = false)
    private Instant minGuestsDeadline;

    // Set by the scheduler at minGuestsDeadline when the minimum was reached. Until then the date is OPEN (or FULL)
    // even with enough guests, because requests the host has not approved yet count in bookedCount.
    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Version
    @Column(name = "version")
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tour_id", nullable = false)
    private Tour tour;

    // end of a one-day tour (startTime + durationHours); null for a tour measured in days
    public LocalTime getEndTime() {
        return durationHours == null ? null : startTime.plusHours(durationHours);
    }

    // Starts tomorrow or later and still takes guests. An OPEN date past its deadline only waits for the scheduler
    // to confirm or cancel it, so it takes no new requests (they would count in a minimum that is already decided).
    // Same rule in ListingSearchSpecs for the search.
    public boolean takesBookings(LocalDate today, Instant now) {
        if (!startDate.isAfter(today)) {
            return false;
        }
        return status == TourDateStatus.CONFIRMED
                || (status == TourDateStatus.OPEN && minGuestsDeadline.isAfter(now));
    }

    public int getFreePlaces() {
        return maxGuests - bookedCount;
    }
}
