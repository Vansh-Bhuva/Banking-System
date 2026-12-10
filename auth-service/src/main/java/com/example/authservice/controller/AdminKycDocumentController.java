package com.example.authservice.controller;

import com.example.authservice.entity.KycDocument;
import com.example.authservice.repository.KycDocumentRepository;
import com.example.authservice.security.CustomUserDetails;
import com.example.authservice.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/kyc/{userId}/documents")
@RequiredArgsConstructor
public class AdminKycDocumentController {

    private final KycDocumentRepository repo;
    private final AuditLogService auditLogService;

    private Long actorId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof CustomUserDetails u)) {
            throw new RuntimeException("Unauthenticated request");
        }
        return u.getUser().getId();
    }

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable Long userId) {
        return repo.findByUserIdOrderByIdAsc(userId).stream()
                .map(m -> Map.<String, Object>of(
                        "id", m.getId(),
                        "type", m.getType().name(),
                        "fileName", m.getFileName(),
                        "contentType", m.getContentType(),
                        "sizeBytes", m.getSizeBytes()))
                .toList();
    }

    @GetMapping("/{docId}")
    public ResponseEntity<byte[]> download(@PathVariable Long userId, @PathVariable Long docId) {
        KycDocument d = repo.findByIdAndUserId(docId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found"));

        auditLogService.log(actorId(), "admin", "VIEW_KYC_DOCUMENT", "USER",
                userId.toString(), "n/a", "type=" + d.getType(), null);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.getContentType()))
                .header("Content-Disposition", "inline; filename=\"" + d.getFileName() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", "no-store")
                .body(d.getData());
    }
}