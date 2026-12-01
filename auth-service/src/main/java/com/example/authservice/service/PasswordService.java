package com.example.authservice.service;

import com.example.authservice.entity.User;
import com.example.authservice.enums.Role;
import com.example.authservice.exception.UserNotFoundException;
import com.example.authservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class PasswordService {

    private static final String PURPOSE = "PASSWORD_RESET";
    private static final String INVALID_CODE = "Invalid or expired code";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final OtpService otpService;
    private final MailService mailService;
    private final AuditLogService auditLogService;

    // ───────────── Step 1: send the OTP ─────────────

    /**
     * signedInUserId != null -> change-password flow (verifies the current password)
     * signedInUserId == null -> forgot-password flow (identified by email, never reveals if it exists)
     */
    public void requestOtp(Long signedInUserId, String email, String currentPassword) {
        if (signedInUserId != null) {
            User user = load(signedInUserId);
            if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
                // 400, not 401: the frontend treats 401 as "session expired"
                throw new IllegalArgumentException("Current password is incorrect");
            }
            otpService.send(PURPOSE, user.getEmail());
            return;
        }
        findResettableCustomer(email).ifPresent(u -> otpService.send(PURPOSE, u.getEmail()));
    }

    // ───────────── Step 2: verify the OTP and set the password ─────────────

    @Transactional
    public void reset(Long signedInUserId, String email, String otp, String newPassword) {
        User user = (signedInUserId != null)
                ? load(signedInUserId)
                : findResettableCustomer(email).orElseThrow(() -> new IllegalArgumentException(INVALID_CODE));

        if (!otpService.verify(PURPOSE, user.getEmail(), otp)) {
            throw new IllegalArgumentException(INVALID_CODE);
        }

        applyNewPassword(user, newPassword);

        auditLogService.log(user.getId(), user.getEmail(),
                signedInUserId != null ? "CHANGE_PASSWORD" : "RESET_PASSWORD",
                "USER", user.getId().toString(), "n/a", "password changed via email OTP", null);

        String to = user.getEmail();
        String name = user.getName();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                mailService.send(to, "Your password was changed",
                        "Hello " + name + ",\n\nYour account password was just changed.\n"
                                + "If this wasn't you, contact the bank immediately.");
            }
        });
    }

    /**
     * The ONE place where a password is replaced (also used by the first-login flow).
     */
    public void applyNewPassword(User user, String newPassword) {
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new IllegalArgumentException("New password must be different from the current password");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setPasswordChangeRequired(false);
        user.setTempPasswordExpiresAt(null);
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);
    }

    // ───────────── helpers ─────────────

    private User load(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new UserNotFoundException("User not found: " + id));
    }

    /**
     * Forgot-password is for active customers only (not admins, not blocked users).
     */
    private Optional<User> findResettableCustomer(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return userRepository.findByEmail(email.trim().toLowerCase())
                .filter(u -> u.getRole() == Role.CUSTOMER)
                .filter(u -> !Boolean.TRUE.equals(u.getBlocked()));
    }
}