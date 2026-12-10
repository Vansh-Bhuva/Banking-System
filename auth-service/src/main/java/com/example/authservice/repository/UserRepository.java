package com.example.authservice.repository;

import com.example.authservice.entity.User;
import com.example.authservice.enums.KycStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    Page<User> findByNameContainingIgnoreCaseOrEmailContainingIgnoreCase(
            String name, String email, Pageable pageable);

    Page<User> findByKycStatus(KycStatus status, Pageable pageable);

    long countByKycStatus(KycStatus status);

    long countByBlocked(Boolean blocked);

    Page<User> findByKycStatusAndKycSubmittedAtIsNotNull(KycStatus status, Pageable pageable);

    long countByKycStatusAndKycSubmittedAtIsNotNull(KycStatus status);

    boolean existsByAadhaarEncrypted(String aadhaar);
    boolean existsByPanEncrypted(String pan);
    boolean existsByAadhaarEncryptedAndIdNot(String aadhaar, Long id);
    boolean existsByPanEncryptedAndIdNot(String pan, Long id);
}