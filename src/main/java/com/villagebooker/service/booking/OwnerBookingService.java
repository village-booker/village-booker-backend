package com.villagebooker.service.booking;

import com.villagebooker.common.exception.ConflictException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.dto.booking.BookingRejectionRequest;
import com.villagebooker.dto.booking.CancellationResponse;
import com.villagebooker.dto.booking.OwnerBookingResponse;
import com.villagebooker.dto.booking.OwnerCancellationRequest;
import com.villagebooker.dto.common.PageResponse;
import com.villagebooker.enums.booking.BookingStatus;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.model.Booking;
import com.villagebooker.repo.booking.BookingRepo;
import com.villagebooker.service.listing.PublicListingService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

// Bookings of the host's listings. A booking of another host's listing is 404, like another guest's booking.
@Service
@RequiredArgsConstructor
public class OwnerBookingService {

    private final BookingRepo bookingRepo;
    private final BookingStatusChanger statusChanger;
    private final BookingCanceller canceller;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PageResponse<OwnerBookingResponse> findMine(Long ownerId, BookingStatus status, Long listingId,
                                                       Pageable pageable) {
        Specification<Booking> spec = (b, q, cb) -> cb.equal(b.get("listing").get("owner").get("id"), ownerId);
        if (status != null) {
            spec = spec.and((b, q, cb) -> cb.equal(b.get("status"), status));
        }
        if (listingId != null) {
            spec = spec.and((b, q, cb) -> cb.equal(b.get("listing").get("id"), listingId));
        }
        return PageResponse.of(bookingRepo.findAll(spec, pageable), OwnerBookingResponse::from);
    }

    @Transactional(readOnly = true)
    public OwnerBookingResponse getMine(Long ownerId, Long bookingId) {
        return OwnerBookingResponse.from(findOwn(ownerId, bookingId));
    }

    // Dates / places stay taken: the booking already holds them since it was created. A listing the admin removed (or
    // that is deleted) takes no new bookings, so its open requests are not approved either; they expire.
    @Transactional
    public OwnerBookingResponse approve(Long ownerId, Long bookingId) {
        Booking booking = findOwn(ownerId, bookingId);
        ListingStatus listingStatus = booking.getListing().getStatus();
        if (!PublicListingService.VISIBLE.contains(listingStatus)) {
            throw new ConflictException(ErrorCode.LISTING_NOT_BOOKABLE,
                    "Listing " + booking.getListing().getId() + " does not take bookings any more.",
                    Map.of("status", listingStatus.name()));
        }
        BookingStatus target = BookingTerms.afterApproval(booking);
        BookingTransitions.check(booking.getStatus(), target);
        statusChanger.requireNotExpired(booking);
        statusChanger.moveTo(booking, target);
        return OwnerBookingResponse.from(booking);
    }

    @Transactional
    public OwnerBookingResponse reject(Long ownerId, Long bookingId, BookingRejectionRequest request) {
        Booking booking = findOwn(ownerId, bookingId);
        statusChanger.moveTo(booking, BookingStatus.REJECTED);
        String reason = request == null ? null : request.reason();
        booking.setCancellationReason(reason == null || reason.isBlank() ? null : reason.trim());
        booking.setCancelledAt(Instant.now(clock));
        if (booking.getTourDate() != null) {
            canceller.releasePlaces(booking);
        }
        return OwnerBookingResponse.from(booking);
    }

    // spec 9.2: the guest gets back everything paid, whatever the cancellation policy
    @Transactional
    public CancellationResponse cancel(Long ownerId, Long bookingId, OwnerCancellationRequest request) {
        return canceller.cancel(findOwn(ownerId, bookingId), BookingStatus.CANCELLED_BY_OWNER, request.reason());
    }

    private Booking findOwn(Long ownerId, Long bookingId) {
        return bookingRepo.findByIdAndListingOwnerId(bookingId, ownerId)
                .orElseThrow(() -> BookingService.bookingNotFound(bookingId));
    }
}
