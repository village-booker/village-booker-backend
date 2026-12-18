package com.villagebooker.controller.booking;

import com.jayway.jsonpath.JsonPath;
import com.villagebooker.common.time.AppTime;
import com.villagebooker.config.TermsProperties;
import com.villagebooker.controller.listing.ListingTestSupport;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.enums.tour.TourDateStatus;
import com.villagebooker.model.Listing;
import com.villagebooker.model.TourDate;
import com.villagebooker.repo.listing.ListingRepo;
import com.villagebooker.repo.tour.TourDateRepo;
import com.villagebooker.repo.user.UserRepo;
import com.villagebooker.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static com.villagebooker.controller.booking.BookingTestSupport.BOOKINGS;
import static com.villagebooker.controller.listing.ListingTestSupport.OWNER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The guest's side: creating bookings and reading them (listings: see BookingTestSupport).
// Runs against the configured database; @Transactional rolls every test back, nothing stays in the DB.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BookingFlowTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepo userRepo;

    @Autowired
    private ListingRepo listingRepo;

    @Autowired
    private TourDateRepo tourDateRepo;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TermsProperties terms;

    @Autowired
    private Clock clock;

    private ListingTestSupport support;
    private BookingTestSupport bookings;
    private String owner;
    private String admin;
    private String guest;

    @BeforeEach
    void setUp() throws Exception {
        support = new ListingTestSupport(mvc, userRepo, jwtService, terms);
        bookings = new BookingTestSupport(mvc);
        owner = support.ownerToken();
        admin = support.adminToken();
        guest = support.userToken();
    }

    @Test
    void bookingWaitsForTheHostWithPriceAndTermsCopied() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate arrival = today().plusDays(10);

        bookings.bookAccommodation(guest, listingId, arrival, arrival.plusDays(2), 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("AWAITING_OWNER_APPROVAL"))
                .andExpect(jsonPath("$.listingType").value("ACCOMMODATION"))
                .andExpect(jsonPath("$.startDate").value(arrival.toString()))
                .andExpect(jsonPath("$.endDate").value(arrival.plusDays(1).toString()))
                .andExpect(jsonPath("$.departureDate").value(arrival.plusDays(2).toString()))
                // 3 adults on 1..4 guests priced 4000..7000: 6000 per night, 2 nights
                .andExpect(jsonPath("$.totalPrice").value(12000))
                .andExpect(jsonPath("$.guestCount").value(3))
                .andExpect(jsonPath("$.adults").value(3))
                .andExpect(jsonPath("$.childAges.length()").value(0))
                .andExpect(jsonPath("$.amountDue").value(12000))
                .andExpect(jsonPath("$.cancellationPolicy").value("NON_REFUNDABLE"))
                .andExpect(jsonPath("$.freeCancellationUntil").doesNotExist())
                .andExpect(jsonPath("$.paymentMethod").value("ON_SITE"))
                .andExpect(jsonPath("$.depositAmount").doesNotExist());
    }

    @Test
    void everyBookingWaitsForTheHostEvenWithADeposit() throws Exception {
        LocalDate arrival = today().plusDays(20);

        Long onSite = approved(support.createAccommodation(owner));
        Instant before = Instant.now();
        String body = bookings.bookAccommodation(guest, onSite, arrival, arrival.plusDays(1), 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("AWAITING_OWNER_APPROVAL"))
                .andReturn().getResponse().getContentAsString();
        assertExpiresAfter(body, before, Duration.ofHours(24));

        Long deposit = approved(support.create(owner, "/accommodations", BookingTestSupport.depositJson()));
        before = Instant.now();
        body = bookings.bookAccommodation(guest, deposit, arrival, arrival.plusDays(1), 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("AWAITING_OWNER_APPROVAL"))
                .andExpect(jsonPath("$.depositPercentage").value(30))
                // 30 % of 5000
                .andExpect(jsonPath("$.depositAmount").value(1500))
                .andExpect(jsonPath("$.amountDue").value(5000))
                .andExpect(jsonPath("$.freeCancellationUntil").value(AppTime.startOfDay(arrival.minusDays(7)).toString()))
                .andReturn().getResponse().getContentAsString();
        assertExpiresAfter(body, before, Duration.ofHours(24));
    }

    // spec 8: the host answers by the start of the stay; for a tour, by the minimum-guests deadline while it is ahead
    @Test
    void requestDeadlineEndsAtTheStartOrAtTheTourMinimumDeadline() throws Exception {
        Long cabin = approved(support.createAccommodation(owner));
        LocalDate tomorrow = today().plusDays(1);
        bookings.bookAccommodation(guest, cabin, tomorrow, tomorrow.plusDays(1), 2)
                .andExpect(jsonPath("$.expiresAt").value(AppTime.startOfDay(tomorrow).toString()));

        Long tourId = approved(support.createTour(owner));
        // minimum deadline 2 days before = the start of tomorrow
        LocalDate start = today().plusDays(3);
        Long dateId = bookings.createDate(owner, tourId, start);
        bookings.bookTour(guest, dateId, 1)
                .andExpect(jsonPath("$.expiresAt").value(AppTime.startOfDay(start.minusDays(2)).toString()));

        // after the minimum deadline (the date confirmed by the scheduler) only the start of the tour limits it
        TourDate date = tourDateRepo.findById(dateId).orElseThrow();
        date.setMinGuestsDeadline(Instant.now().minusSeconds(60));
        date.setStatus(TourDateStatus.CONFIRMED);
        date.setConfirmedAt(Instant.now().minusSeconds(30));
        tourDateRepo.saveAndFlush(date);
        Instant before = Instant.now();
        String body = bookings.bookTour(support.userToken(), dateId, 1)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        assertExpiresAfter(body, before, Duration.ofHours(24));
    }

    @Test
    void takenNightsAreRejectedButTheDepartureDayIsFree() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate d = today().plusDays(10);

        bookings.bookAccommodation(guest, listingId, d, d.plusDays(2), 2).andExpect(status().isCreated());
        bookings.bookAccommodation(support.userToken(), listingId, d.plusDays(1), d.plusDays(3), 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATES_NOT_AVAILABLE"));
        bookings.bookAccommodation(support.userToken(), listingId, d.plusDays(2), d.plusDays(4), 2)
                .andExpect(status().isCreated());

        mvc.perform(post(OWNER + "/" + listingId + "/unavailable-periods")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"startDate\": \"%s\", \"endDate\": \"%s\"}".formatted(d.plusDays(10), d.plusDays(10))))
                .andExpect(status().isCreated());
        bookings.bookAccommodation(guest, listingId, d.plusDays(9), d.plusDays(12), 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DATES_NOT_AVAILABLE"));
    }

    @Test
    void onlyApprovedListingsOfOtherHostsAreBookable() throws Exception {
        LocalDate d = today().plusDays(10);
        Long pending = support.createAccommodation(owner);
        bookings.bookAccommodation(guest, pending, d, d.plusDays(1), 2)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("LISTING_NOT_FOUND"));

        Long listingId = approved(pending);
        bookings.bookAccommodation(owner, listingId, d, d.plusDays(1), 2)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CANNOT_BOOK_OWN_LISTING"));

        Listing listing = listingRepo.findById(listingId).orElseThrow();
        listing.setStatus(ListingStatus.PAUSED_BY_OWNER);
        listingRepo.saveAndFlush(listing);
        bookings.bookAccommodation(guest, listingId, d, d.plusDays(1), 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LISTING_NOT_BOOKABLE"));

        Long tourId = approved(support.createTour(owner));
        bookings.bookAccommodation(guest, tourId, d, d.plusDays(1), 2)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LISTING_TYPE_MISMATCH"));
    }

    @Test
    void guestCountAndDatesAreChecked() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate today = today();

        bookings.bookAccommodation(guest, listingId, today.plusDays(5), today.plusDays(6), 5)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GUEST_COUNT_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.params.max").value(4));
        bookings.bookAccommodation(guest, listingId, today.plusDays(5), today.plusDays(5), 2)
                .andExpect(jsonPath("$.code").value("BOOKING_DATES_INVALID"));
        bookings.bookAccommodation(guest, listingId, today.minusDays(1), today.plusDays(1), 2)
                .andExpect(jsonPath("$.code").value("BOOKING_DATES_INVALID"));
        // the host needs time to answer: arrival tomorrow at the earliest
        bookings.bookAccommodation(guest, listingId, today, today.plusDays(1), 2)
                .andExpect(jsonPath("$.code").value("BOOKING_DATES_INVALID"));
        // the last night at most 3 months ahead (app.booking.max-months-ahead)
        bookings.bookAccommodation(guest, listingId, today.plusMonths(3), today.plusMonths(3).plusDays(2), 2)
                .andExpect(jsonPath("$.code").value("BOOKING_DATES_INVALID"))
                .andExpect(jsonPath("$.params.maxMonths").value(3));
        bookings.bookAccommodation(guest, listingId, today.plusMonths(3).minusDays(1), today.plusMonths(3).plusDays(1), 2)
                .andExpect(status().isCreated());
        mvc.perform(post(BOOKINGS + "/accommodations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + guest)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingId\": %d, \"arrival\": \"%s\", \"departure\": \"%s\"}"
                                .formatted(listingId, today.plusDays(5), today.plusDays(6))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.adults.code").value("NotNull"));
        bookings.bookAccommodation(guest, listingId, today.plusDays(1), today.plusDays(2), 2)
                .andExpect(status().isCreated());
    }

    // the minimum is being decided: a new request would count in it, so the date takes none until the scheduler ran
    @Test
    void openDatePastItsDeadlineTakesNoBookings() throws Exception {
        Long tourId = approved(support.createTour(owner));
        Long dateId = bookings.createDate(owner, tourId, today().plusDays(20));
        TourDate date = tourDateRepo.findById(dateId).orElseThrow();
        date.setMinGuestsDeadline(Instant.now().minusSeconds(1));
        tourDateRepo.saveAndFlush(date);

        bookings.bookTour(guest, dateId, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOUR_DATE_NOT_BOOKABLE"));
    }

    // every request holds the nights for up to a day: at most 5 waiting for hosts at once (app.booking.max-pending-requests)
    @Test
    void aGuestHasAtMostFiveRequestsWaitingAtOnce() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate arrival = today().plusDays(10);
        Long first = null;
        for (int i = 0; i < 5; i++) {
            Long id = bookings.book(guest, listingId, arrival.plusDays(2L * i), arrival.plusDays(2L * i + 1), 2);
            first = first == null ? id : first;
        }

        bookings.bookAccommodation(guest, listingId, arrival.plusDays(20), arrival.plusDays(21), 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOO_MANY_PENDING_BOOKINGS"))
                .andExpect(jsonPath("$.params.max").value(5));

        // once the host answers one, there is room again
        bookings.approve(owner, first).andExpect(status().isOk());
        bookings.bookAccommodation(guest, listingId, arrival.plusDays(20), arrival.plusDays(21), 2)
                .andExpect(status().isCreated());
    }

    @Test
    void childrenPayByAgeAndTakeAPlace() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate arrival = today().plusDays(10);

        // 2 adults + a child of 8 (0.67) + a baby (0) = 2.67 on 1..4 guests priced 4000..7000:
        // 4000 + 3000 * 1.67 / 3 = 5670 per night, 2 nights
        bookings.bookAccommodation(guest, listingId, arrival, arrival.plusDays(2), 2, 8, 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalPrice").value(11340))
                .andExpect(jsonPath("$.guestCount").value(4))
                .andExpect(jsonPath("$.adults").value(2))
                .andExpect(jsonPath("$.childAges[0]").value(8))
                .andExpect(jsonPath("$.childAges[1]").value(2));

        // a baby takes a bed too: 4 adults + a baby is 5 on a place for 4
        bookings.bookAccommodation(guest, listingId, arrival.plusDays(5), arrival.plusDays(6), 4, 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("GUEST_COUNT_OUT_OF_RANGE"));
        // 13 and older is an adult
        bookings.bookAccommodation(guest, listingId, arrival.plusDays(5), arrival.plusDays(6), 1, 13)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CHILD_AGE_INVALID"))
                .andExpect(jsonPath("$.params.maxAge").value(12));
        // babies only: the price for minGuests, never below it
        bookings.bookAccommodation(guest, listingId, arrival.plusDays(5), arrival.plusDays(6), 1, 0)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalPrice").value(4000));

        Long tourId = approved(support.createTour(owner));
        Long dateId = bookings.createDate(owner, tourId, today().plusDays(20));
        // 3500 + 0.67 * 3500 for the child of 5, nothing for the baby
        bookings.bookTour(guest, dateId, 1, 5, 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalPrice").value(5845))
                .andExpect(jsonPath("$.guestCount").value(3));
        assertDate(dateId, 3, TourDateStatus.OPEN);
    }

    @Test
    void adultsOnlyTourTakesNoChildren() throws Exception {
        Long tourId = approved(support.create(owner, "/tours",
                ListingTestSupport.tourJson().replace("}", ", \"childrenAllowed\": false}")));
        Long dateId = bookings.createDate(owner, tourId, today().plusDays(20));

        bookings.bookTour(guest, dateId, 2, 10)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CHILDREN_NOT_ALLOWED"));
        bookings.bookTour(guest, dateId, 2).andExpect(status().isCreated());
    }

    @Test
    void tourBookingsFillTheDate() throws Exception {
        Long tourId = approved(support.createTour(owner));
        Long dateId = bookings.createDate(owner, tourId, today().plusDays(20));

        bookings.bookTour(guest, dateId, 1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.listingType").value("TOUR"))
                .andExpect(jsonPath("$.tourDateId").value(dateId))
                .andExpect(jsonPath("$.endDate").value(today().plusDays(21).toString()))
                .andExpect(jsonPath("$.departureDate").doesNotExist())
                .andExpect(jsonPath("$.startTime").value(startsWith("09:00")))
                .andExpect(jsonPath("$.endTime").doesNotExist())
                .andExpect(jsonPath("$.totalPrice").value(3500));
        assertDate(dateId, 1, TourDateStatus.OPEN);

        // the minimum (2) is reached, but the date is confirmed only at its deadline (scheduler)
        bookings.bookTour(support.userToken(), dateId, 1).andExpect(status().isCreated());
        assertDate(dateId, 2, TourDateStatus.OPEN);

        bookings.bookTour(support.userToken(), dateId, 11)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOUR_DATE_CAPACITY_EXCEEDED"))
                .andExpect(jsonPath("$.params.freePlaces").value(10));
        bookings.bookTour(support.userToken(), dateId, 10).andExpect(status().isCreated());
        assertDate(dateId, 12, TourDateStatus.FULL);

        bookings.bookTour(support.userToken(), dateId, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOUR_DATE_NOT_BOOKABLE"));
        bookings.bookTour(guest, 999999999L, 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TOUR_DATE_NOT_FOUND"));
    }

    @Test
    void guestSeesOnlyOwnBookingsNewestFirst() throws Exception {
        Long listingId = approved(support.createAccommodation(owner));
        LocalDate d = today().plusDays(10);
        Long first = bookings.book(guest, listingId, d, d.plusDays(1), 2);
        Long second = bookings.book(guest, listingId, d.plusDays(5), d.plusDays(6), 2);
        Long someoneElses = bookings.book(support.userToken(), listingId, d.plusDays(10), d.plusDays(11), 2);

        mvc.perform(get(BOOKINGS).header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(second))
                .andExpect(jsonPath("$.content[0].listingName").value("Brvnara na Tari"))
                .andExpect(jsonPath("$.content[1].id").value(first));
        mvc.perform(get(BOOKINGS).param("size", "1").header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalPages").value(2));

        mvc.perform(get(BOOKINGS + "/" + first).header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first));
        mvc.perform(get(BOOKINGS + "/" + someoneElses).header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_FOUND"));
    }

    @Test
    void bookingsNeedAToken() throws Exception {
        mvc.perform(get(BOOKINGS)).andExpect(status().isUnauthorized());
        mvc.perform(post(BOOKINGS + "/accommodations").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    private LocalDate today() {
        return AppTime.today(clock);
    }

    private Long approved(Long listingId) throws Exception {
        support.approveListing(admin, listingId).andExpect(status().isOk());
        return listingId;
    }

    private void assertDate(Long dateId, int bookedCount, TourDateStatus status) {
        TourDate date = tourDateRepo.findById(dateId).orElseThrow();
        assertThat(date.getBookedCount()).isEqualTo(bookedCount);
        assertThat(date.getStatus()).isEqualTo(status);
    }

    private static void assertExpiresAfter(String body, Instant before, Duration timeout) {
        Instant expiresAt = Instant.parse(JsonPath.read(body, "$.expiresAt"));
        assertThat(expiresAt).isBetween(before.plus(timeout), Instant.now().plus(timeout));
    }
}
