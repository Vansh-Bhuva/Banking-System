package com.banking.frauddetectionservice.service;

import com.banking.frauddetectionservice.model.FraudAlert;
import com.banking.frauddetectionservice.repository.FraudAlertRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminFraudService {

    private final FraudAlertRepository repo;

    public Map<String, Object> list(String status, String severity, int page, int size) {
        Pageable p = PageRequest.of(page, size, Sort.by("createdAt").descending());
        Page<FraudAlert> result;

        if (status != null && severity != null)
            result = repo.findByStatusAndSeverity(status, severity, p);
        else if (status != null)
            result = repo.findByStatus(status, p);
        else if (severity != null)
            result = repo.findBySeverity(severity, p);
        else
            result = repo.findAll(p);

        return Map.of(
                "content", result.getContent(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "page", page
        );
    }

    public FraudAlert dismiss(String id, String reviewer, String notes) {
        return review(id, "DISMISSED", reviewer, notes);
    }

    public FraudAlert markAction(String id, String reviewer, String notes) {
        return review(id, "ACTION_TAKEN", reviewer, notes);
    }

    private FraudAlert review(String id, String newStatus, String reviewer, String notes) {
        FraudAlert a = repo.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found"));

        if (!"OPEN".equals(a.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Alert has already been reviewed");
        }

        a.setStatus(newStatus);
        a.setReviewedBy(reviewer);
        a.setReviewedAt(LocalDateTime.now());
        a.setNotes(notes);
        log.info("Alert {} marked {} by {}", id, newStatus, reviewer);
        return repo.save(a);
    }
}