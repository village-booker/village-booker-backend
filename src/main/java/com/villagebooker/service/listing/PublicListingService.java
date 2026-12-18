package com.villagebooker.service.listing;

import com.villagebooker.common.exception.BadRequestException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.common.time.AppTime;
import com.villagebooker.dto.common.PageResponse;
import com.villagebooker.dto.feature.FeatureResponse;
import com.villagebooker.dto.listing.AvailabilityResponse;
import com.villagebooker.dto.listing.DateRangeResponse;
import com.villagebooker.dto.listing.ListingCardResponse;
import com.villagebooker.dto.listing.ListingImageResponse;
import com.villagebooker.dto.listing.ListingResponse;
import com.villagebooker.dto.listing.ListingSearchRequest;
import com.villagebooker.dto.listing.PublicListingResponse;
import com.villagebooker.dto.tour.TourDateResponse;
import com.villagebooker.enums.booking.BookingStatus;
import com.villagebooker.enums.listing.ImageStatus;
import com.villagebooker.enums.listing.ListingSort;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.enums.listing.ListingType;
import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.Accommodation;
import com.villagebooker.model.Listing;
import com.villagebooker.model.Tour;
import com.villagebooker.model.User;
import com.villagebooker.repo.booking.BookingRepo;
import com.villagebooker.repo.listing.AccommodationRepo;
import com.villagebooker.repo.listing.ListingRepo;
import com.villagebooker.repo.listing.TourRepo;
import com.villagebooker.repo.listing.UnavailablePeriodRepo;
import com.villagebooker.repo.tour.TourDateRepo;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

// What guests see: search, listing page, accommodation calendar. No login needed (SecurityConfig).
// Search shows only APPROVED listings; a listing page is also open for PAUSED_BY_OWNER (guests who already booked it).
@Service
@RequiredArgsConstructor
public class PublicListingService {

    static final int MAX_SEARCH_DAYS = 90;
    static final int MAX_CALENDAR_DAYS = 366;

    // listings a guest can open (their page, reviews, favorites); only APPROVED ones can be booked
    public static final Set<ListingStatus> VISIBLE = Set.of(ListingStatus.APPROVED, ListingStatus.PAUSED_BY_OWNER);
    private static final List<TourDateStatus> BOOKABLE_DATE = List.of(TourDateStatus.OPEN, TourDateStatus.CONFIRMED);

    // a blocked host's listings stay visible but take no new bookings; their existing bookings are left to the admin
    public static boolean bookable(Listing listing) {
        return listing.getStatus() == ListingStatus.APPROVED && listing.getOwner().getBlockedAt() == null;
    }

    private final ListingRepo listingRepo;
    private final AccommodationRepo accommodationRepo;
    private final TourRepo tourRepo;
    private final TourDateRepo tourDateRepo;
    private final BookingRepo bookingRepo;
    private final UnavailablePeriodRepo unavailablePeriodRepo;
    private final MainImages mainImages;
    private final ListingPrices prices;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PageResponse<ListingCardResponse> search(ListingSearchRequest request, Pageable page) {
        LocalDate today = AppTime.today(clock);
        Instant now = Instant.now(clock);
        checkSearch(request, today);
        GuestGroup group = searchedGroup(request);
        if (group != null) {
            prices.checkChildAges(group);
        }
        BigDecimal units = prices.priceUnits(group != null ? group : GuestGroup.SEARCH_DEFAULT);
        ListingSort sort = request.sort() != null ? request.sort() : ListingSort.NEWEST;
        PageRequest pageable = PageRequest.of(page.getPageNumber(), page.getPageSize(), sortOf(sort, request.type()));

        // with a type the subtype repository is used, because only there the price can be sorted on
        Page<? extends Listing> result = switch (request.type()) {
            case null -> listingRepo.findAll(
                    PublicListingService.<Listing>spec(request, group, units, today, now, sort), pageable);
            case ACCOMMODATION -> accommodationRepo.findAll(
                    PublicListingService.<Accommodation>spec(request, group, units, today, now, sort), pageable);
            case TOUR -> tourRepo.findAll(
                    PublicListingService.<Tour>spec(request, group, units, today, now, sort), pageable);
        };
        Map<Long, String> images = mainImages.forGuests(result.getContent());
        return PageResponse.of(result, listing -> card(listing, request, group, images.get(listing.getId())));
    }

    // null when the search names nobody; adults default to two when only children are given
    private static GuestGroup searchedGroup(ListingSearchRequest r) {
        boolean children = r.childAges() != null && !r.childAges().isEmpty();
        if (r.adults() == null && !children) {
            return null;
        }
        return new GuestGroup(r.adults() != null ? r.adults() : GuestGroup.SEARCH_DEFAULT.adults(), r.childAges());
    }

    @Transactional(readOnly = true)
    public PublicListingResponse get(Long listingId) {
        Listing listing = findVisible(listingId);
        ListingResponse full = ListingResponse.from(listing);
        User host = listing.getOwner();

        LocalDate today = AppTime.today(clock);
        Instant now = Instant.now(clock);
        List<TourDateResponse> dates = listing instanceof Tour
                ? tourDateRepo.findByTourIdAndStatusInAndStartDateGreaterThanEqualOrderByStartDateAscStartTimeAsc(
                                listingId, BOOKABLE_DATE, today.plusDays(1)).stream()
                        .filter(d -> d.takesBookings(today, now) && d.getFreePlaces() > 0)
                        .map(TourDateResponse::from)
                        .toList()
                : List.of();

        return new PublicListingResponse(
                full.id(), full.type(), bookable(listing), full.name(), full.description(),
                full.minGuests(), full.maxGuests(), full.address(), full.place(),
                full.municipality(), full.latitude(), full.longitude(), full.cancellationPolicy(),
                full.paymentMethod(), full.depositPercentage(), full.freeCancellationDays(), full.refundPercentage(),
                full.rating(), full.reviewCount(), full.accommodation(), full.tour(),
                full.images().stream().filter(i -> i.status() == ImageStatus.APPROVED).toList(),
                full.features(),
                new PublicListingResponse.Host(host.getId(), host.getFirstName(), host.getImageUrl(), host.getCreatedAt()),
                dates);
    }

    // taken nights between from and to (default: today .. today + 1 year), bookings and blocks merged
    @Transactional(readOnly = true)
    public AvailabilityResponse availability(Long listingId, LocalDate from, LocalDate to) {
        if (!(findVisible(listingId) instanceof Accommodation)) {
            throw OwnerListingService.typeMismatch(listingId);
        }
        LocalDate today = AppTime.today(clock);
        LocalDate start = from != null ? from : today;
        LocalDate end = to != null ? to : start.plusDays(MAX_CALENDAR_DAYS - 1);
        if (end.isBefore(start) || start.plusDays(MAX_CALENDAR_DAYS).isBefore(end)) {
            throw new BadRequestException(ErrorCode.DATE_RANGE_INVALID,
                    "to must not be before from, and the range can have at most " + MAX_CALENDAR_DAYS + " days.",
                    Map.of("maxDays", MAX_CALENDAR_DAYS));
        }

        List<DateRangeResponse> taken = Stream.concat(
                        bookingRepo.findOverlapping(listingId, start, end, BookingStatus.ACTIVE).stream()
                                .map(b -> new DateRangeResponse(b.getStartDate(), b.getEndDate())),
                        unavailablePeriodRepo.findOverlapping(listingId, start, end).stream()
                                .map(p -> new DateRangeResponse(p.getStartDate(), p.getEndDate())))
                .toList();
        return new AvailabilityResponse(start, end, merge(taken));
    }

    private Listing findVisible(Long listingId) {
        return listingRepo.findById(listingId)
                .filter(l -> VISIBLE.contains(l.getStatus()))
                .map(l -> (Listing) Hibernate.unproxy(l))
                .orElseThrow(() -> OwnerListingService.listingNotFound(listingId));
    }

    private static void checkSearch(ListingSearchRequest r, LocalDate today) {
        if ((r.dateFrom() == null) != (r.dateTo() == null)) {
            throw datesInvalid("dateFrom and dateTo go together.");
        }
        if (r.dateFrom() != null) {
            if (r.dateFrom().isBefore(today) || !r.dateTo().isAfter(r.dateFrom())) {
                throw datesInvalid("dateFrom must be today or later and dateTo after dateFrom.");
            }
            if (r.dateFrom().plusDays(MAX_SEARCH_DAYS).isBefore(r.dateTo())) {
                throw datesInvalid("The searched period can have at most " + MAX_SEARCH_DAYS + " days.");
            }
        }
        boolean priceUsed = r.minPrice() != null || r.maxPrice() != null
                || r.sort() == ListingSort.PRICE_ASC || r.sort() == ListingSort.PRICE_DESC;
        if (priceUsed && r.type() == null) {
            throw new BadRequestException(ErrorCode.PRICE_FILTER_NEEDS_TYPE,
                    "Price filters and price sorting need a listing type.");
        }
        if (r.minPrice() != null && r.maxPrice() != null && r.minPrice().compareTo(r.maxPrice()) > 0) {
            throw new BadRequestException(ErrorCode.PRICE_RANGE_INVALID, "minPrice must not be greater than maxPrice.");
        }
    }

    private static BadRequestException datesInvalid(String message) {
        return new BadRequestException(ErrorCode.DATE_RANGE_INVALID, message, Map.of("maxDays", MAX_SEARCH_DAYS));
    }

    private static <T extends Listing> Specification<T> spec(ListingSearchRequest request, GuestGroup group,
                                                             BigDecimal units, LocalDate today, Instant now,
                                                             ListingSort sort) {
        Specification<T> search = ListingSearchSpecs.search(request, group, units, today, now);
        boolean byNightPrice = request.type() == ListingType.ACCOMMODATION
                && (sort == ListingSort.PRICE_ASC || sort == ListingSort.PRICE_DESC);
        if (byNightPrice) {
            return search.and(ListingSearchSpecs.orderByNightPrice(units, sort == ListingSort.PRICE_ASC));
        }
        return sort == ListingSort.RATING ? search.and(ListingSearchSpecs.orderByRating()) : search;
    }

    // accommodation price depends on the group, so it is sorted in the specification (orderByNightPrice)
    private static Sort sortOf(ListingSort sort, ListingType type) {
        Sort newest = Sort.by(Sort.Direction.DESC, "id");
        return switch (sort) {
            case NEWEST -> newest;
            case RATING -> Sort.unsorted();
            case PRICE_ASC, PRICE_DESC -> type == ListingType.TOUR
                    ? Sort.by(sort == ListingSort.PRICE_ASC ? Sort.Direction.ASC : Sort.Direction.DESC,
                    "pricePerPerson").and(newest)
                    : Sort.unsorted();
        };
    }

    // a card without search data: accommodation priced for two adults, no total
    public ListingCardResponse card(Listing listing, String mainImageUrl) {
        return card((Listing) Hibernate.unproxy(listing), ListingSearchRequest.EMPTY, null, mainImageUrl);
    }

    private ListingCardResponse card(Listing listing, ListingSearchRequest r, GuestGroup group, String mainImageUrl) {
        ListingType type;
        BigDecimal price;
        BigDecimal total = null;
        switch (listing) {
            case Accommodation a -> {
                type = ListingType.ACCOMMODATION;
                GuestGroup priced = group != null ? group : GuestGroup.SEARCH_DEFAULT;
                price = prices.accommodationPerNight(a, priced);
                if (r.dateFrom() != null) {
                    total = prices.accommodationTotal(a, priced, r.dateFrom(), r.dateTo());
                }
            }
            case Tour t -> {
                type = ListingType.TOUR;
                price = t.getPricePerPerson();
                if (group != null) {
                    total = prices.tourTotal(t, group);
                }
            }
            default -> throw new IllegalStateException("Unknown listing type: " + listing.getClass());
        }
        return new ListingCardResponse(listing.getId(), type, listing.getName(), listing.getPlace(),
                listing.getMunicipality(), listing.getMinGuests(), listing.getMaxGuests(),
                price, total, listing.getRating(), listing.getReviewCount(), mainImageUrl);
    }

    // overlapping or touching closed intervals become one
    private static List<DateRangeResponse> merge(List<DateRangeResponse> ranges) {
        List<DateRangeResponse> sorted = ranges.stream().sorted(Comparator.comparing(DateRangeResponse::startDate)).toList();
        List<DateRangeResponse> merged = new ArrayList<>();
        for (DateRangeResponse r : sorted) {
            if (!merged.isEmpty() && !r.startDate().isAfter(merged.getLast().endDate().plusDays(1))) {
                DateRangeResponse last = merged.removeLast();
                LocalDate end = r.endDate().isAfter(last.endDate()) ? r.endDate() : last.endDate();
                merged.add(new DateRangeResponse(last.startDate(), end));
            } else {
                merged.add(r);
            }
        }
        return merged;
    }
}
