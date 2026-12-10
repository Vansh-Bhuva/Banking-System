package com.example.authservice.service;

import com.example.authservice.entity.KycDocument;
import com.example.authservice.entity.User;
import com.example.authservice.enums.KycDocumentType;
import com.example.authservice.enums.KycStatus;
import com.example.authservice.enums.Role;
import com.example.authservice.repository.KycDocumentRepository;
import com.example.authservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class KycService {

    private static final long MAX_BYTES = 2L * 1024 * 1024;

    private final UserRepository userRepository;
    private final KycDocumentRepository documentRepository;

    @Value("${kyc.strict-id-validation:true}")
    private boolean strict;

    @Transactional
    public void submit(Long userId, String aadhaarRaw, String panRaw,
                       MultipartFile idProof, MultipartFile panCard, MultipartFile selfie) {

        User u = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        if (u.getRole() != Role.CUSTOMER) {
            throw new IllegalStateException("KYC applies to customers only");
        }
        if (u.getKycStatus() == KycStatus.FULL_KYC) {
            throw new IllegalStateException("KYC already verified");
        }
        if (u.getKycStatus() == KycStatus.PENDING && u.getKycSubmittedAt() != null) {
            throw new IllegalStateException("KYC already submitted - awaiting review");
        }

        // ── identity numbers ──
        String aadhaar = aadhaarRaw == null ? "" : aadhaarRaw.replaceAll("\\s", "");
        String pan = panRaw == null ? "" : panRaw.trim().toUpperCase();

        if (!aadhaar.matches("\\d{12}")) {
            throw new IllegalArgumentException("Aadhaar must be 12 digits");
        }
        if (!pan.matches("[A-Z]{5}[0-9]{4}[A-Z]")) {
            throw new IllegalArgumentException("PAN format is invalid (example: ABCPE1234F)");
        }
        if (strict) {
            if (aadhaar.charAt(0) < '2' || !Verhoeff.isValid(aadhaar)) {
                throw new IllegalArgumentException("Aadhaar number is not valid. Please check it.");
            }
            if (pan.charAt(3) != 'P') {
                throw new IllegalArgumentException("PAN must belong to an individual (4th letter P)");
            }
        }

        if (userRepository.existsByAadhaarEncryptedAndIdNot(aadhaar, userId)
                || userRepository.existsByPanEncryptedAndIdNot(pan, userId)) {
            throw new IllegalArgumentException("These ID details are already linked to another customer");
        }

        // ── documents ──
        validateFile(idProof, "ID proof", false);
        validateFile(panCard, "PAN card", false);
        validateFile(selfie, "Selfie", true);

        documentRepository.deleteAllForUser(userId);            // a resubmission replaces the old set
        documentRepository.save(toDocument(userId, KycDocumentType.ID_PROOF, idProof));
        documentRepository.save(toDocument(userId, KycDocumentType.PAN_CARD, panCard));
        documentRepository.save(toDocument(userId, KycDocumentType.SELFIE, selfie));

        u.setAadhaarEncrypted(aadhaar);
        u.setPanEncrypted(pan);
        u.setKycSubmittedAt(LocalDateTime.now());
        u.setKycRejectionReason(null);
        u.setKycStatus(KycStatus.PENDING);
        userRepository.save(u);

        log.info("KYC submitted by user {}", userId);
    }

    // ───────────── helpers ─────────────

    private void validateFile(MultipartFile f, String label, boolean imageOnly) {
        if (f == null || f.isEmpty()) {
            throw new IllegalArgumentException(label + " is required");
        }
        if (f.getSize() > MAX_BYTES) {
            throw new IllegalArgumentException(label + " must be 2 MB or smaller");
        }
        String type;
        try {
            type = sniff(f.getInputStream().readNBytes(8));
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read " + label);
        }
        if (type == null || (imageOnly && type.equals("application/pdf"))) {
            throw new IllegalArgumentException(label + " must be "
                    + (imageOnly ? "a JPG or PNG image" : "a JPG, PNG or PDF file"));
        }
    }

    /** Decides the type from the file's real bytes, never from what the browser claims. */
    private String sniff(byte[] h) {
        if (h.length >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF)
            return "image/jpeg";
        if (h.length >= 4 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G')
            return "image/png";
        if (h.length >= 4 && h[0] == '%' && h[1] == 'P' && h[2] == 'D' && h[3] == 'F')
            return "application/pdf";
        return null;
    }

    private KycDocument toDocument(Long userId, KycDocumentType type, MultipartFile f) {
        try {
            byte[] bytes = f.getBytes();
            KycDocument d = new KycDocument();
            d.setUserId(userId);
            d.setType(type);
            d.setContentType(sniff(bytes));
            d.setFileName(cleanName(f.getOriginalFilename()));
            d.setSizeBytes(bytes.length);
            d.setData(bytes);
            return d;
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read the uploaded file");
        }
    }

    private String cleanName(String name) {
        if (name == null || name.isBlank()) return "document";
        String base = name.replace("\\", "/");
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_");
        return base.length() > 100 ? base.substring(0, 100) : base;
    }
}