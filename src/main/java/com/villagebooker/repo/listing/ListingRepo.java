package com.villagebooker.repo.listing;

import java.util.List;
import com.villagebooker.enums.listing.ListingStatus;
import com.villagebooker.model.Listing;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ListingRepo extends JpaRepository<Listing, Long>, JpaSpecificationExecutor<Listing> {

    // serializes booking creation and unavailable-period changes for one listing (spec 5.0)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Listing l where l.id = :id")
    Optional<Listing> findByIdForUpdate(@Param("id") Long id);

    Page<Listing> findByStatus(ListingStatus status, Pageable pageable);

    Page<Listing> findByOwnerIdAndStatusNot(Long ownerId, ListingStatus status, Pageable pageable);

    long countByOwnerIdAndStatusNot(Long ownerId, ListingStatus status);

    @Query("select l.id from Listing l where l.owner.id = :ownerId"
            + " and l.status <> com.villagebooker.enums.listing.ListingStatus.DELETED order by l.id")
    List<Long> findIdsByOwnerIdNotDeleted(@Param("ownerId") Long ownerId);
}
