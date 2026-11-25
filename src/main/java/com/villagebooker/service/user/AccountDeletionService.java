package com.villagebooker.service.user;

import com.villagebooker.common.exception.BadRequestException;
import com.villagebooker.common.exception.ConflictException;
import com.villagebooker.common.exception.ErrorCode;
import com.villagebooker.common.exception.ForbiddenException;
import com.villagebooker.common.exception.NotFoundException;
import com.villagebooker.common.hash.Sha256;
import com.villagebooker.dto.user.AdminDeleteUserRequest;
import com.villagebooker.dto.user.DeleteAccountRequest;
import com.villagebooker.enums.booking.BookingStatus;
import com.villagebooker.enums.user.Role;
import com.villagebooker.model.Booking;
import com.villagebooker.model.Listing;
import com.villagebooker.model.User;
import com.villagebooker.repo.auth.PasswordResetTokenRepo;
import com.villagebooker.repo.booking.BookingRepo;
import com.villagebooker.repo.listing.ListingRepo;
import com.villagebooker.repo.notification.EmailMessageRepo;
import com.villagebooker.repo.user.FavoriteRepo;
import com.villagebooker.repo.user.UserRepo;
import com.villagebooker.service.booking.BookingCanceller;
import com.villagebooker.service.listing.ListingLifecycleService;
import com.villagebooker.storage.ImageStorage;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class AccountDeletionService {

    private static final BigDecimal FULL_REFUND = BigDecimal.valueOf(100);

    private final UserRepo userRepo;
    private final ListingRepo listingRepo;
    private final BookingRepo bookingRepo;
    private final FavoriteRepo favoriteRepo;
    private final PasswordResetTokenRepo passwordResetTokenRepo;
    private final EmailMessageRepo emailRepo;
    private final ListingLifecycleService listingLifecycle;
    private final BookingCanceller canceller;
    private final ImageStorage imageStorage;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate tx;
    private final Clock clock;

    public void deleteOwn(Long userId, DeleteAccountRequest request) {
        User current = userRepo.findById(userId).orElseThrow(() -> userNotFound(userId));
        if (!passwordEncoder.matches(request.currentPassword(), current.getPasswordHash())) {
            throw new BadRequestException(ErrorCode.CURRENT_PASSWORD_INVALID, "The current password is not correct.");
        }
        String imagePublicId = tx.execute(status -> {
            User user = lockDeletable(userId);
            List<Listing> listings = lockListings(userId);
            List<Booking> active = activeBookings(userId);
            if (!active.isEmpty()) {
                throw new ConflictException(ErrorCode.ACCOUNT_HAS_ACTIVE_BOOKINGS,
                        "The account has " + active.size() + " active bookings.",
                        Map.of("activeBookings", active.size(), "bookingIds", active.stream().map(Booking::getId).toList()));
            }
            return anonymize(user, listings, userId, null);
        });
        deleteFile(imagePublicId);
    }

    public void deleteByAdmin(Long userId, Long adminId, AdminDeleteUserRequest request) {
        String reason = request.reason().trim();
        String imagePublicId = tx.execute(status -> {
            User user = lockDeletable(userId);
            List<Listing> listings = lockListings(userId);
            for (Booking booking : activeBookings(userId)) {
                canceller.cancelByAdmin(booking, reason, FULL_REFUND);
            }
            user.setBannedEmailHash(Sha256.hex(user.getEmail()));
            return anonymize(user, listings, adminId, reason);
        });
        deleteFile(imagePublicId);
    }

    private User lockDeletable(Long userId) {
        User user = userRepo.findByIdForUpdate(userId).orElseThrow(() -> userNotFound(userId));
        if (user.getDeletedAt() != null) {
            throw new ConflictException(ErrorCode.USER_ALREADY_DELETED, "User " + userId + " is already deleted.");
        }
        if (user.getRole() == Role.ADMIN) {
            throw new ForbiddenException(ErrorCode.CANNOT_DELETE_ADMIN, "An admin account cannot be deleted.");
        }
        return user;
    }

    private List<Listing> lockListings(Long ownerId) {
        List<Listing> listings = new ArrayList<>();
        for (Long id : listingRepo.findIdsByOwnerIdNotDeleted(ownerId)) {
            listingRepo.findByIdForUpdate(id).map(l -> (Listing) Hibernate.unproxy(l)).ifPresent(listings::add);
        }
        return listings;
    }

    private List<Booking> activeBookings(Long userId) {
        return Stream.concat(
                        bookingRepo.findByGuestIdAndStatusIn(userId, BookingStatus.ACTIVE).stream(),
                        bookingRepo.findByListingOwnerIdAndStatusIn(userId, BookingStatus.ACTIVE).stream())
                .toList();
    }

    private String anonymize(User user, List<Listing> listings, Long deletedBy, String reason) {
        Long userId = user.getId();
        Instant now = Instant.now(clock);
        for (Listing listing : listings) {
            listingLifecycle.closeForDeletedAccount(listing, deletedBy, reason);
        }
        favoriteRepo.deleteAllByUserId(userId);
        passwordResetTokenRepo.closeUnused(userId, now);
        emailRepo.deleteAllByRecipientId(userId);

        String imagePublicId = user.getImagePublicId();
        user.setEmail("deleted-" + userId + "@deleted.invalid");
        user.setPasswordHash("!deleted");
        user.setFirstName(null);
        user.setLastName(null);
        user.setPhone(null);
        user.setImageUrl(null);
        user.setImagePublicId(null);
        user.setBankAccount(null);
        user.setDeletedAt(now);
        user.setDeletionReason(reason);
        return imagePublicId;
    }

    private void deleteFile(String publicId) {
        if (publicId != null) {
            imageStorage.delete(publicId);
        }
    }

    private static NotFoundException userNotFound(Long userId) {
        return new NotFoundException(ErrorCode.USER_NOT_FOUND, "User " + userId + " not found.");
    }
}
