package com.example.authservice.service;

import com.example.authservice.dto.AdminUserResponse;
import com.example.authservice.entity.User;
import com.example.authservice.enums.KycStatus;
import com.example.authservice.repository.KycDocumentRepository;
import com.example.authservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.authservice.enums.Role;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminUserService {

    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final MailService mailService;
    private final KycDocumentRepository kycDocumentRepository;

    public Map<String, Object> searchUsers(String search, int page, int size) {
        Pageable p = PageRequest.of(page, size, Sort.by("id").descending());
        Page<User> result = (search == null || search.isBlank())
                ? userRepository.findAll(p)
                : userRepository
                .findByNameContainingIgnoreCaseOrEmailContainingIgnoreCase(
                        search, search, p);

        return Map.of(
                "content", result.getContent().stream().map(this::map).toList(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "page", page
        );
    }

    public AdminUserResponse getUser(Long id) {
        return map(find(id));
    }

    public Map<String, Object> pendingKyc(int page, int size) {
        Pageable p = PageRequest.of(page, size, Sort.by("kycSubmittedAt").ascending()); // oldest first
        Page<User> result = userRepository
                .findByKycStatusAndKycSubmittedAtIsNotNull(KycStatus.PENDING, p);
        return Map.of(
                "content", result.getContent().stream().map(this::map).toList(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "page", page
        );
    }

    @Transactional
    public AdminUserResponse approveKyc(Long userId, Long actorId, String actorEmail) {
        User u = find(userId);
        requireAwaitingReview(u);

        if (kycDocumentRepository.countByUserId(u.getId()) < 3) {
            throw new IllegalStateException(
                    "The three KYC documents are missing. Reject this submission so the customer can resubmit.");
        }

        String before = "KYC=" + u.getKycStatus();
        u.setKycStatus(KycStatus.FULL_KYC);
        u.setKycVerifiedAt(LocalDateTime.now());
        u.setKycRejectionReason(null);
        userRepository.save(u);

        auditLogService.log(actorId, actorEmail, "APPROVE_KYC",
                "USER", userId.toString(), before, "KYC=FULL_KYC", null);

        mailAfterCommit(u.getEmail(), "Your KYC is verified",
                "Hello " + u.getName() + ",\n\nYour KYC has been verified. "
                        + "You can now open a bank account.");
        return map(u);
    }

    @Transactional
    public AdminUserResponse rejectKyc(Long userId, String reason, Long actorId, String actorEmail) {
        User u = find(userId);
        requireAwaitingReview(u);

        String before = "KYC=" + u.getKycStatus();
        u.setKycStatus(KycStatus.REJECTED);
        u.setKycRejectionReason(reason);
        u.setKycVerifiedAt(null);
        userRepository.save(u);

        auditLogService.log(actorId, actorEmail, "REJECT_KYC",
                "USER", userId.toString(), before, "KYC=REJECTED reason=" + reason, null);

        mailAfterCommit(u.getEmail(), "Your KYC was not approved",
                "Hello " + u.getName() + ",\n\nYour KYC submission was not approved.\n"
                        + "Reason: " + reason + "\n\nPlease correct the details and submit again.");
        return map(u);
    }

    /**
     * Only a real, still-pending submission from a customer can be approved or rejected.
     */
    private void requireAwaitingReview(User u) {
        if (u.getRole() != Role.CUSTOMER) {
            throw new IllegalStateException("KYC applies to customers only");
        }
        if (u.getKycStatus() != KycStatus.PENDING || u.getKycSubmittedAt() == null) {
            throw new IllegalStateException(
                    "No KYC submission is awaiting review for this user (status: "
                            + u.getKycStatus() + ")");
        }
        if (u.getAadhaarEncrypted() == null || u.getPanEncrypted() == null) {
            throw new IllegalStateException("This user has not submitted Aadhaar and PAN");
        }
    }

    private void mailAfterCommit(String to, String subject, String body) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    mailService.send(to, subject, body);
                } catch (Exception e) {
                    log.warn("Could not send email to {}: {}", to, e.getMessage());
                }
            }
        });
    }

    @Transactional
    public AdminUserResponse blockUser(Long userId, Long actorId, String actorEmail) {
        User u = find(userId);
        String before = "blocked=" + u.getBlocked();
        u.setBlocked(true);
        userRepository.save(u);
        auditLogService.log(actorId, actorEmail, "BLOCK_USER",
                "USER", userId.toString(), before, "blocked=true", null);
        return map(u);
    }

    @Transactional
    public AdminUserResponse unblockUser(Long userId, Long actorId, String actorEmail) {
        User u = find(userId);
        String before = "blocked=" + u.getBlocked();
        u.setBlocked(false);
        userRepository.save(u);
        auditLogService.log(actorId, actorEmail, "UNBLOCK_USER",
                "USER", userId.toString(), before, "blocked=false", null);
        return map(u);
    }

    private User find(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("User not found: " + id));
    }

    private AdminUserResponse map(User u) {
        AdminUserResponse r = new AdminUserResponse();
        if (u.getAadhaarEncrypted() != null) {
            String a = u.getAadhaarEncrypted();
            r.setAadhaarMasked("XXXXXXXX" + a.substring(a.length() - 4));
        }
        if (u.getPanEncrypted() != null) {
            String p = u.getPanEncrypted();
            r.setPanMasked("XXXXX" + p.substring(5, 9) + "X");
        }
        r.setId(u.getId());
        r.setName(u.getName());
        r.setEmail(u.getEmail());
        r.setRole(u.getRole());
        r.setKycStatus(u.getKycStatus());
        r.setBlocked(u.getBlocked());
        r.setKycVerifiedAt(u.getKycVerifiedAt());
        r.setKycRejectionReason(u.getKycRejectionReason());
        r.setKycSubmittedAt(u.getKycSubmittedAt());
        return r;
    }
}