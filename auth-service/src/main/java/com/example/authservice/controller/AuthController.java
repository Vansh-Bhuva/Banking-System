package com.example.authservice.controller;

import com.example.authservice.dto.*;
import com.example.authservice.enums.KycStatus;
import com.example.authservice.repository.UserRepository;
import com.example.authservice.security.JwtService;
import com.example.authservice.service.AuthService;
import com.example.authservice.service.KycService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final KycService kycService;

    @Value("${internal.key}")
    private String expectedInternalKey;

    private Long currentUserId() {
        Object p = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (p instanceof com.example.authservice.security.CustomUserDetails cud) {
            return cud.getUser().getId();
        }
        if (p instanceof Long l) return l;
        throw new RuntimeException("Unauthenticated");
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request) {

        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/password/change")
    public ResponseEntity<AuthResponse> changePassword(
            @RequestHeader("Authorization") String authHeader,
            @Valid @RequestBody ChangePasswordRequest req) {
        return ResponseEntity.ok(authService.changePassword(authHeader.replaceFirst("^Bearer ", ""), req));
    }

    @GetMapping("/internal/users/{userId}/email")
    public ResponseEntity<String> getUserEmail(@PathVariable Long userId) {
        return ResponseEntity.ok(
                userRepository.findById(userId)
                        .orElseThrow(() -> new RuntimeException("User not found"))
                        .getEmail()
        );
    }

    @GetMapping("/kyc/me")
    public ResponseEntity<Map<String, Object>> myKyc() {
        var u = userRepository.findById(currentUserId())
                .orElseThrow(() -> new RuntimeException("User not found"));

        Map<String, Object> body = new HashMap<>();
        body.put("userId", u.getId());
        body.put("kycStatus", u.getKycStatus().name());
        body.put("submittedAt", u.getKycSubmittedAt() != null ? u.getKycSubmittedAt().toString() : null);
        body.put("verifiedAt", u.getKycVerifiedAt() != null ? u.getKycVerifiedAt().toString() : null);
        body.put("rejectionReason", u.getKycRejectionReason());
        return ResponseEntity.ok(body);
    }

    @PostMapping(value = "/kyc/submit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> submitKyc(
            @RequestParam("aadhaar") String aadhaar,
            @RequestParam("pan") String pan,
            @RequestParam("idProof") MultipartFile idProof,
            @RequestParam("panCard") MultipartFile panCard,
            @RequestParam("selfie") MultipartFile selfie) {

        kycService.submit(currentUserId(), aadhaar, pan, idProof, panCard, selfie);
        return ResponseEntity.ok(Map.of(
                "message", "KYC submitted. It is usually reviewed within one working day."));
    }

    @GetMapping("/users/{userId}/kyc")
    public ResponseEntity<?> getKyc(@PathVariable Long userId) {
        var user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(Map.of(
                "userId", user.getId(),
                "kycStatus", user.getKycStatus().name(),
                "submittedAt", String.valueOf(user.getKycSubmittedAt()),
                "verifiedAt", String.valueOf(user.getKycVerifiedAt())
        ));
    }

    @PostMapping("/internal/service-token")
    public ResponseEntity<Map<String, String>> issueServiceToken(
            @RequestHeader(value = "X-Internal-Key", required = false) String internalKey) {

        if (!expectedInternalKey.equals(internalKey)) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "forbidden"));
        }

        String token = jwtService.generateServiceToken(
                0L, "system@bank.local", "System", "ADMIN");

        return ResponseEntity.ok(Map.of("token", token));
    }

    @GetMapping("/profile")
    public ResponseEntity<ProfileResponse> getProfile() {
        Long userId = currentUserId();
        var u = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return ResponseEntity.ok(mapToProfile(u));
    }

    private ProfileResponse mapToProfile(com.example.authservice.entity.User u) {
        ProfileResponse r = new ProfileResponse();
        r.setId(u.getId());
        r.setName(u.getName());
        r.setEmail(u.getEmail());
        r.setRole(u.getRole());
        r.setPhone(u.getPhone());
        r.setKycStatus(u.getKycStatus());
        r.setBlocked(u.getBlocked());
        r.setKycSubmittedAt(u.getKycSubmittedAt());
        r.setKycVerifiedAt(u.getKycVerifiedAt());
        r.setKycRejectionReason(u.getKycRejectionReason());
        return r;
    }
}