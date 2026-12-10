package com.example.authservice.repository;

import com.example.authservice.entity.KycDocument;
import com.example.authservice.enums.KycDocumentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KycDocumentRepository extends JpaRepository<KycDocument, Long> {

    interface Meta {
        Long getId();
        KycDocumentType getType();
        String getFileName();
        String getContentType();
        long getSizeBytes();
    }

    List<Meta> findByUserIdOrderByIdAsc(Long userId);

    Optional<KycDocument> findByIdAndUserId(Long id, Long userId);

    long countByUserId(Long userId);

    @Modifying
    @Query("DELETE FROM KycDocument d WHERE d.userId = :userId")
    void deleteAllForUser(@Param("userId") Long userId);
}