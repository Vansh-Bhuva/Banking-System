package com.example.authservice.controller;

import com.example.authservice.dto.PasswordOtpRequest;
import com.example.authservice.dto.PasswordResetRequest;
import com.example.authservice.exception.InvalidCredentialsException;
import com.example.authservice.security.CustomUserDetails;
import com.example.authservice.service.PasswordService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth/password")
@RequiredArgsConstructor
public class PasswordController {

    private final PasswordService service;

    @PostMapping("/otp")
    public ResponseEntity<Map<String, String>> sendOtp(@Valid @RequestBody PasswordOtpRequest req) {
        service.requestOtp(resolveUserId(req.getEmail()), req.getEmail(), req.getCurrentPassword());
        return ResponseEntity.ok(Map.of(
                "message", "If the details are valid, a verification code has been sent to the email."));
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, String>> reset(@Valid @RequestBody PasswordResetRequest req) {
        service.reset(resolveUserId(req.getEmail()), req.getEmail(), req.getOtp(), req.getNewPassword());
        return ResponseEntity.ok(Map.of("message", "Password changed successfully."));
    }

    /**
     * Email supplied  -> forgot-password flow: identity is the email, the JWT is ignored (returns null).
     * No email        -> signed-in flow: identity is the JWT user. Anonymous callers get 401.
     * Identity is NEVER taken from both places, so one user can't act on another's account.
     */
    private Long resolveUserId(String email) {
        if (email != null && !email.isBlank()) return null;

        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails u) {
            return u.getUser().getId();
        }
        throw new InvalidCredentialsException("Authentication required");
    }
}