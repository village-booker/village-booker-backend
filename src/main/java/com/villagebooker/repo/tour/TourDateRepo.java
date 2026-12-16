package com.villagebooker.repo.tour;

import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.TourDate;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TourDateRepo extends JpaRepository<TourDate, Long> {

    // serializes capacity checks (bookedCount) for one tour date (spec 5.1)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from TourDate d where d.id = :id")
    Optional<TourDate> findByIdForUpdate(@Param("id") Long id);

    @Query("select d.tour.id from TourDate d where d.id = :id")
    Optional<Long> findTourIdById(@Param("id") Long id);

    // one tour has at most one non-cancelled date per start day and time (several times on one day are fine)
    boolean existsByTourIdAndStartDateAndStartTimeAndStatusNot(Long tourId, LocalDate startDate, LocalTime startTime,
                                                             TourDateStatus status);

    List<TourDate> findByTourIdAndStartDateGreaterThanEqualOrderByStartDateAscStartTimeAsc(Long tourId, LocalDate from);

    // upcoming dates a guest can book (statuses OPEN, CONFIRMED)
    List<TourDate> findByTourIdAndStatusInAndStartDateGreaterThanEqualOrderByStartDateAscStartTimeAsc(
            Long tourId, Collection<TourDateStatus> statuses, LocalDate from);

    // scheduler: dates past their minimum deadline that are not confirmed yet -> CONFIRMED or CANCELLED
    @Query("""
            select d.id from TourDate d
            where d.status in :statuses and d.confirmedAt is null and d.minGuestsDeadline < :now
            order by d.id
            """)
    List<Long> findIdsToSettle(@Param("statuses") Collection<TourDateStatus> statuses, @Param("now") Instant now);

    // scheduler: finished dates -> COMPLETED
    @Query("""
            select d.id from TourDate d
            where d.status in :statuses and d.confirmedAt is not null and d.endDate < :today
            order by d.id
            """)
    List<Long> findIdsEndedBefore(@Param("statuses") Collection<TourDateStatus> statuses,
                                  @Param("today") LocalDate today);
}
