package com.villagebooker.controller.user;

import com.jayway.jsonpath.JsonPath;
import com.villagebooker.common.time.AppTime;
import com.villagebooker.config.TermsProperties;
import com.villagebooker.controller.booking.BookingTestSupport;
import com.villagebooker.controller.listing.ListingTestSupport;
import com.villagebooker.enums.booking.BookingStatus;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.model.Booking;
import com.villagebooker.repo.booking.BookingRepo;
import com.villagebooker.repo.listing.ListingRepo;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Deleting an account anonymizes it: past bookings and reviews stay (under a former user), listings are deleted.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountDeletionFlowTest {

    private static final String PASSWORD = "secret-pass-123";
    private static final String ADMIN_USERS = "/api/admin/users";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepo userRepo;

    @Autowired
    private ListingRepo listingRepo;

    @Autowired
    private BookingRepo bookingRepo;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TermsProperties terms;

    @Autowired
    private Clock clock;

    private ListingTestSupport support;
    private BookingTestSupport bookings;
    private String admin;
    private String host;
    private String guest;
    private LocalDate d;

    @BeforeEach
    void setUp() throws Exception {
        support = new ListingTestSupport(mvc, userRepo, jwtService, terms);
        bookings = new BookingTestSupport(mvc);
        admin = support.adminToken();
        host = support.ownerToken();
        guest = support.userToken();
        d = AppTime.today(clock).plusDays(20);
    }

    @Test
    void aGuestDeletesTheAccountAndTheReviewStaysUnderAFormerUser() throws Exception {
        Long cabin = approved(support.createAccommodation(host));
        Long stay = bookings.bookApproved(guest, host, cabin, d, d.plusDays(2), 2);
        Booking booking = bookingRepo.findById(stay).orElseThrow();
        booking.setStartDate(AppTime.today(clock).minusDays(3));
        booking.setEndDate(AppTime.today(clock).minusDays(2));
        booking.setStatus(BookingStatus.COMPLETED);
        bookingRepo.saveAndFlush(booking);
        mvc.perform(post("/api/bookings/" + stay + "/review").header(HttpHeaders.AUTHORIZATION, "Bearer " + guest)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rating\": 5, \"comment\": \"Divno\"}"))
                .andExpect(status().isCreated());
        Long guestId = idOf(guest);
        String email = emailOf(guest);

        deleteOwn(guest, "wrong-pass-123")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INVALID"));
        deleteOwn(guest, PASSWORD).andExpect(status().isNoContent());

        // the old token and the old login are gone
        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(status().isUnauthorized());
        login(email).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/listings/" + cabin + "/reviews"))
                .andExpect(jsonPath("$.content[0].comment").value("Divno"))
                .andExpect(jsonPath("$.content[0].guestFirstName").value(nullValue()));
        mvc.perform(get(ADMIN_USERS + "/" + guestId).header(HttpHeaders.AUTHORIZATION, "Bearer " + admin))
                .andExpect(jsonPath("$.deletedAt").exists())
                .andExpect(jsonPath("$.deletionReason").value(nullValue()))
                .andExpect(jsonPath("$.firstName").value(nullValue()))
                .andExpect(jsonPath("$.email").value("deleted-" + guestId + "@deleted.invalid"));
        // the past booking is still there for the host
        mvc.perform(get("/api/owner/bookings/" + stay).header(HttpHeaders.AUTHORIZATION, "Bearer " + host))
                .andExpect(jsonPath("$.booking.status").value("COMPLETED"))
                .andExpect(jsonPath("$.guest.email").value("deleted-" + guestId + "@deleted.invalid"));
        // the user deleted the account themselves, so the email can be used again
        register(email).andExpect(status().isCreated());
    }

    @Test
    void aHostWithActiveBookingsCannotDeleteTheAccountUntilTheyAreOver() throws Exception {
        Long cabin = approved(support.createAccommodation(host));
        Long upcoming = bookings.book(guest, cabin, d, d.plusDays(1), 2);

        deleteOwn(host, PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_HAS_ACTIVE_BOOKINGS"))
                .andExpect(jsonPath("$.params.bookingIds[0]").value(upcoming));
        // and the guest with that booking cannot either
        deleteOwn(guest, PASSWORD).andExpect(status().isConflict());

        mvc.perform(post("/api/bookings/" + upcoming + "/cancel").header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(status().isOk());
        deleteOwn(host, PASSWORD).andExpect(status().isNoContent());

        assertThat(listingRepo.findById(cabin).orElseThrow().getStatus()).isEqualTo(ListingStatus.DELETED);
        mvc.perform(get("/api/listings/" + cabin)).andExpect(status().isNotFound());
    }

    @Test
    void theAdminDeletesAHostCancelsTheBookingsAndBansTheEmail() throws Exception {
        Long cabin = approved(support.create(host, "/accommodations", BookingTestSupport.depositJson()));
        Long paid = bookings.bookApproved(guest, host, cabin, d, d.plusDays(2), 2);
        bookings.pay(guest, paid).andExpect(status().isOk());
        Long hostId = idOf(host);
        String email = emailOf(host);

        adminDelete(hostId, "Fake listings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deletedAt").exists())
                .andExpect(jsonPath("$.deletionReason").value("Fake listings"))
                .andExpect(jsonPath("$.listingCount").value(0));

        mvc.perform(get("/api/bookings/" + paid).header(HttpHeaders.AUTHORIZATION, "Bearer " + guest))
                .andExpect(jsonPath("$.status").value("CANCELLED_BY_ADMIN"))
                .andExpect(jsonPath("$.cancellationReason").value("Fake listings"));
        mvc.perform(get("/api/admin/bookings/" + paid).header(HttpHeaders.AUTHORIZATION, "Bearer " + admin))
                .andExpect(jsonPath("$.payments[0].refundAmount").value(3000.0));
        assertThat(listingRepo.findById(cabin).orElseThrow().getStatus()).isEqualTo(ListingStatus.DELETED);

        register(email)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_BANNED"));
        adminDelete(hostId, "Again")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USER_ALREADY_DELETED"));
    }

    @Test
    void adminsAreNotDeletedAndOnlyAdminsDeleteOthers() throws Exception {
        adminDelete(idOf(admin), "No").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CANNOT_DELETE_ADMIN"));
        mvc.perform(post(ADMIN_USERS + "/" + idOf(guest) + "/delete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + host)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"x\"}"))
                .andExpect(status().isForbidden());
        adminDelete(idOf(guest), " ").andExpect(status().isBadRequest());
    }

    private Long approved(Long listingId) throws Exception {
        support.approveListing(admin, listingId).andExpect(status().isOk());
        return listingId;
    }

    private ResultActions deleteOwn(String token, String password) throws Exception {
        return mvc.perform(post("/api/users/me/delete").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\": \"%s\"}".formatted(password)));
    }

    private ResultActions adminDelete(Long userId, String reason) throws Exception {
        return mvc.perform(post(ADMIN_USERS + "/" + userId + "/delete").header(HttpHeaders.AUTHORIZATION, "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"%s\"}".formatted(reason)));
    }

    private ResultActions login(String email) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD)));
    }

    private ResultActions register(String email) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s", "firstName": "Ana", "lastName": "Anić", "acceptTerms": true}
                        """.formatted(email, PASSWORD)));
    }

    private Long idOf(String token) throws Exception {
        return ((Number) JsonPath.read(me(token), "$.id")).longValue();
    }

    private String emailOf(String token) throws Exception {
        return JsonPath.read(me(token), "$.email");
    }

    private String me(String token) throws Exception {
        return mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
