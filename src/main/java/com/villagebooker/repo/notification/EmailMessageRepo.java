package com.villagebooker.repo.notification;

import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import com.villagebooker.model.EmailMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface EmailMessageRepo extends JpaRepository<EmailMessage, Long>, JpaSpecificationExecutor<EmailMessage> {

    List<EmailMessage> findByRecipientIdOrderById(Long recipientId);

    boolean existsByRecipientIdAndCreatedAtAfter(Long recipientId, Instant after);

    @Modifying(flushAutomatically = true)
    @Query("delete from EmailMessage e where e.recipient.id = :recipientId")
    int deleteAllByRecipientId(@Param("recipientId") Long recipientId);

    @EntityGraph(attributePaths = "recipient")
    Optional<EmailMessage> findWithRecipientById(Long id);

    @Override
    @EntityGraph(attributePaths = "recipient")
    Page<EmailMessage> findAll(Specification<EmailMessage> spec, Pageable pageable);
}
