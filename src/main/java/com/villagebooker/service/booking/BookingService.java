package com.villagebooker.service.booking;

import com.villagebooker.common.exception.BadRequestException;
import com.villagebooker.common.exception.ConflictException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.common.exception.NotFoundException;
import com.villagebooker.common.time.AppTime;
import com.villagebooker.config.BookingProperties;
import com.villagebooker.dto.booking.AccommodationBookingRequest;
import com.villagebooker.dto.booking.BookingCancellationRequest;
import com.villagebooker.dto.booking.BookingResponse;
import com.villagebooker.dto.booking.CancellationResponse;
import com.villagebooker.dto.booking.TourBookingRequest;
import com.villagebooker.dto.common.PageResponse;
import com.villagebooker.enums.booking.BookingStatus;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.model.Accommodation;
import com.villagebooker.model.Booking;
import com.villagebooker.model.Listing;
import com.villagebooker.model.Tour;
import com.villagebooker.model.TourDate;
import com.villagebooker.repo.booking.BookingRepo;
import com.villagebooker.repo.listing.ListingRepo;
import com.villagebooker.repo.listing.UnavailablePeriodRepo;
import com.villagebooker.repo.tour.TourDateRepo;
import com.villagebooker.repo.user.UserRepo;
import com.villagebooker.service.auth.EmailVerificationService;
import com.villagebooker.service.listing.GuestGroup;
import com.villagebooker.service.listing.ListingPrices;
import com.villagebooker.service.listing.OwnerListingService;
import com.villagebooker.service.listing.PublicListingService;
import com.villagebooker.service.notification.BookingCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepo bookingRepo;
    private final ListingRepo listingRepo;
    private final UnavailablePeriodRepo unavailablePeriodRepo;
    private final TourDateRepo tourDateRepo;
    private final UserRepo userRepo;
    private final BookingStatusChanger statusChanger;
    private final BookingCanceller canceller;
    private final BookingProperties properties;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final EmailVerificationService emailVerification;
    private final ListingPrices prices;

    @Transactional
    public BookingResponse createAccommodation(Long guestId, AccommodationBookingRequest request) {
        emailVerification.requireVerified(guestId);
        checkPendingRequests(guestId);
        GuestGroup group = new GuestGroup(request.adults(), request.childAges());
        prices.checkChildAges(group);
        LocalDate start = request.arrival();
        LocalDate end = request.departure().minusDays(1);
        LocalDate today = AppTime.today(clock);
        int maxMonths = properties.maxMonthsAhead();
        if (end.isBefore(start) || !start.isAfter(today) || end.isAfter(today.plusMonths(maxMonths))) {
            throw new BadRequestException(ErrorCode.BOOKING_DATES_INVALID,
                    "arrival must be tomorrow or later, departure after arrival and the last night at most "
                            + maxMonths + " months ahead.",
                    Map.of("maxMonths", maxMonths));
        }

        // same lock as unavailable periods and listing deletion (spec 5.0): the checks below see a stable state
        Listing listing = lockBookableListing(request.listingId(), guestId);
        if (!(listing instanceof Accommodation accommodation)) {
            throw OwnerListingService.typeMismatch(listing.getId());
        }
        checkGuestCount(group.headcount(), listing);
        if (bookingRepo.existsOverlapping(listing.getId(), start, end, BookingStatus.ACTIVE)
                || unavailablePeriodRepo.existsOverlapping(listing.getId(), start, end)) {
            throw new ConflictException(ErrorCode.DATES_NOT_AVAILABLE, "Some of these nights are not available.");
        }

        Booking booking = newBooking(guestId, listing, group, request.note(), start, end);
        BookingTerms.copy(listing, booking,
                prices.accommodationTotal(accommodation, group, request.arrival(), request.departure()));
        return BookingResponse.from(save(booking));
    }

    @Transactional
    public BookingResponse createTour(Long guestId, TourBookingRequest request) {
        emailVerification.requireVerified(guestId);
        checkPendingRequests(guestId);
        GuestGroup group = new GuestGroup(request.adults(), request.childAges());
        prices.checkChildAges(group);
        Long tourId = tourDateRepo.findTourIdById(request.tourDateId())
                .orElseThrow(() -> tourDateNotFound(request.tourDateId()));
        // lock order Listing -> TourDate (spec 5): listing deletion locks the listing too
        Listing listing = lockBookableListing(tourId, guestId);
        Tour tour = (Tour) listing;
        if (group.hasChildren() && !tour.isChildrenAllowed()) {
            throw new BadRequestException(ErrorCode.CHILDREN_NOT_ALLOWED, "This tour is for adults only.");
        }
        TourDate date = tourDateRepo.findByIdForUpdate(request.tourDateId())
                .orElseThrow(() -> tourDateNotFound(request.tourDateId()));
        if (!date.takesBookings(AppTime.today(clock), Instant.now(clock))) {
            throw new ConflictException(ErrorCode.TOUR_DATE_NOT_BOOKABLE,
                    "Tour date " + date.getId() + " no longer takes bookings.",
                    Map.of("status", date.getStatus().name()));
        }
        int freePlaces = date.getFreePlaces();
        if (group.headcount() > freePlaces) {
            throw new ConflictException(ErrorCode.TOUR_DATE_CAPACITY_EXCEEDED,
                    "Only " + freePlaces + " places are left on this tour date.",
                    Map.of("freePlaces", freePlaces));
        }
        TourDateSeats.take(date, group.headcount());

        Booking booking = newBooking(guestId, listing, group, request.note(), date.getStartDate(), date.getEndDate());
        booking.setTourDate(date);
        BookingTerms.copy(listing, booking, prices.tourTotal(tour, group));
        return BookingResponse.from(save(booking));
    }

    // a listing that does not exist for guests (pending, rejected, deleted) is 404; a paused one or one whose host
    // is blocked is visible but closed (the guest is not told why)
    private Listing lockBookableListing(Long listingId, Long guestId) {
        Listing listing = listingRepo.findByIdForUpdate(listingId)
                .filter(l -> l.getStatus() == ListingStatus.APPROVED || l.getStatus() == ListingStatus.PAUSED_BY_OWNER)
                .map(l -> (Listing) Hibernate.unproxy(l))
                .orElseThrow(() -> OwnerListingService.listingNotFound(listingId));
        if (!PublicListingService.bookable(listing)) {
            throw new ConflictException(ErrorCode.LISTING_NOT_BOOKABLE,
                    "Listing " + listingId + " does not take bookings at the moment.",
                    Map.of("status", listing.getStatus().name()));
        }
        if (listing.getOwner().getId().equals(guestId)) {
            throw new BadRequestException(ErrorCode.CANNOT_BOOK_OWN_LISTING, "A host cannot book their own listing.");
        }
        return listing;
    }

    // every request holds nights or places for up to a day, so one guest cannot hold many at once
    private void checkPendingRequests(Long guestId) {
        int max = properties.maxPendingRequests();
        if (bookingRepo.countByGuestIdAndStatus(guestId, BookingStatus.AWAITING_OWNER_APPROVAL) >= max) {
            throw new ConflictException(ErrorCode.TOO_MANY_PENDING_BOOKINGS,
                    "At most " + max + " booking requests can wait for hosts at once.", Map.of("max", max));
        }
    }

    // accommodation only: a tour's min / max count for the whole date (spec 1.3), checked as capacity.
    // Children of any age count: they take a bed like everyone else.
    private static void checkGuestCount(int guestCount, Listing listing) {
        if (guestCount < listing.getMinGuests() || guestCount > listing.getMaxGuests()) {
            throw new BadRequestException(ErrorCode.GUEST_COUNT_OUT_OF_RANGE,
                    "The number of guests must be between " + listing.getMinGuests() + " and "
                            + listing.getMaxGuests() + ".",
                    Map.of("min", listing.getMinGuests(), "max", listing.getMaxGuests()));
        }
    }

    private Booking newBooking(Long guestId, Listing listing, GuestGroup group, String note,
                               LocalDate start, LocalDate end) {
        Booking booking = new Booking();
        booking.setGuest(userRepo.getReferenceById(guestId));
        booking.setListing(listing);
        booking.setGuestCount(group.headcount());
        booking.setAdults(group.adults());
        booking.setChildAges(new ArrayList<>(group.childAges()));
        booking.setNote(note == null || note.isBlank() ? null : note.trim());
        booking.setStartDate(start);
        booking.setEndDate(end);
        return booking;
    }

    // the host approves every booking, whatever the payment method
    private Booking save(Booking booking) {
        statusChanger.start(booking, BookingStatus.AWAITING_OWNER_APPROVAL);
        Booking saved = bookingRepo.save(booking);
        events.publishEvent(new BookingCreatedEvent(saved.getId()));
        return saved;
    }

    @Transactional(readOnly = true)
    public PageResponse<BookingResponse> findMine(Long guestId, Pageable pageable) {
        return PageResponse.of(bookingRepo.findByGuestId(guestId, pageable), BookingResponse::from);
    }

    @Transactional(readOnly = true)
    public BookingResponse getMine(Long guestId, Long bookingId) {
        return BookingResponse.from(findOwn(guestId, bookingId));
    }

    // what the guest would get back if they cancelled now; nothing changes
    @Transactional(readOnly = true)
    public CancellationResponse previewCancellation(Long guestId, Long bookingId) {
        return canceller.preview(findOwn(guestId, bookingId), BookingStatus.CANCELLED_BY_GUEST);
    }

    @Transactional
    public CancellationResponse cancel(Long guestId, Long bookingId, BookingCancellationRequest request) {
        return canceller.cancel(findOwn(guestId, bookingId), BookingStatus.CANCELLED_BY_GUEST,
                request == null ? null : request.reason());
    }

    // another guest's booking is 404, not 403: its existence is nobody else's business
    public Booking findOwn(Long guestId, Long bookingId) {
        return bookingRepo.findByIdAndGuestId(bookingId, guestId)
                .orElseThrow(() -> bookingNotFound(bookingId));
    }

    public static NotFoundException bookingNotFound(Long bookingId) {
        return new NotFoundException(ErrorCode.BOOKING_NOT_FOUND, "Booking " + bookingId + " not found.");
    }

    private static NotFoundException tourDateNotFound(Long dateId) {
        return new NotFoundException(ErrorCode.TOUR_DATE_NOT_FOUND, "Tour date " + dateId + " not found.");
    }
}
