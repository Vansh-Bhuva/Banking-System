package com.banking.accountservice.service;

import com.banking.accountservice.dto.AdminAccountResponse;
import com.banking.accountservice.model.Account;
import com.banking.accountservice.model.AccountStatus;
import com.banking.accountservice.repository.AccountRepository;
import com.banking.accountservice.security.BearerToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.banking.accountservice.client.AuthServiceClient;

import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminAccountService {

    private final AccountRepository accountRepository;
    private final AuditLogService auditLogService;

    private final AuthServiceClient authServiceClient;

    public Map<String, Object> searchAccounts(String search,
                                              AccountStatus status,
                                              int page, int size) {
        Pageable p = PageRequest.of(page, size, Sort.by("createdAt").descending());
        Page<Account> result;

        if (search != null && !search.isBlank()) {
            result = accountRepository
                    .findByAccountNumberContainingOrAccountHolderNameContainingIgnoreCase(
                            search, search, p);
        } else if (status != null) {
            result = accountRepository.findByStatus(status, p);
        } else {
            result = accountRepository.findAll(p);
        }

        return Map.of(
                "content", result.getContent().stream().map(this::map).toList(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "page", page
        );
    }

    public AdminAccountResponse getAccount(String accountNumber) {
        return map(find(accountNumber));
    }

    @Transactional
    public AdminAccountResponse freeze(String accountNumber, Long actorId) {
        Account a = find(accountNumber);
        requireStatus(a, "freeze", AccountStatus.ACTIVE);
        return changeStatus(a, AccountStatus.FROZEN, "FREEZE_ACCOUNT", actorId, null);
    }

    @Transactional
    public AdminAccountResponse unfreeze(String accountNumber, Long actorId) {
        Account a = find(accountNumber);
        requireStatus(a, "unfreeze", AccountStatus.FROZEN);
        return changeStatus(a, AccountStatus.ACTIVE, "UNFREEZE_ACCOUNT", actorId, null);
    }

    @Transactional
    public AdminAccountResponse markDormant(String accountNumber, Long actorId) {
        Account a = find(accountNumber);
        requireStatus(a, "mark dormant", AccountStatus.ACTIVE, AccountStatus.FROZEN);
        return changeStatus(a, AccountStatus.DORMANT, "MARK_DORMANT", actorId, null);
    }

    /**
     * Dormant (or blocked) -> active, after the customer has been re-verified.
     */
    @Transactional
    public AdminAccountResponse reactivate(String accountNumber, String reason, Long actorId) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A reactivation note is required");
        }
        Account a = find(accountNumber);
        requireStatus(a, "reactivate", AccountStatus.DORMANT, AccountStatus.BLOCKED);
        verifyKycStillValid(a);

        String note = reason.trim();
        if (note.length() > 150) note = note.substring(0, 150);   // keep the audit column short

        return changeStatus(a, AccountStatus.ACTIVE, "REACTIVATE_ACCOUNT", actorId, note);
    }

    // ───────────── helpers ─────────────

    private void requireStatus(Account a, String action, AccountStatus... allowed) {
        for (AccountStatus s : allowed) {
            if (a.getStatus() == s) return;
        }
        throw new IllegalStateException("Cannot " + action + " an account that is " + a.getStatus());
    }

    /**
     * Same rule createAccount uses: the holder must not be PENDING or REJECTED.
     */
    /** Re-checks the account holder's KYC before reactivation (uses the admin's own token). */
    private void verifyKycStillValid(Account a) {
        Map<String, Object> user;
        try {
            user = authServiceClient.getUserAsAdmin(a.getUserId(), BearerToken.current());
        } catch (Exception e) {
            throw new IllegalStateException("Unable to verify KYC status. Try again.");
        }
        String status = (String) user.get("kycStatus");
        if ("PENDING".equals(status) || "REJECTED".equals(status)) {
            throw new IllegalStateException(
                    "Holder's KYC is " + status + ". Complete KYC re-verification before reactivating.");
        }
    }

    private AdminAccountResponse changeStatus(Account a, AccountStatus to, String action,
                                              Long actorId, String note) {
        String before = "status=" + a.getStatus();
        a.setStatus(to);
        accountRepository.save(a);

        String after = "status=" + to + (note != null ? " note=" + note : "");
        auditLogService.log(actorId, "admin", action, "ACCOUNT", a.getAccountNumber(),
                before, after, null);
        return map(a);
    }

    private Account find(String accountNumber) {
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new RuntimeException(
                        "Account not found: " + accountNumber));
    }

    private AdminAccountResponse map(Account a) {
        AdminAccountResponse r = new AdminAccountResponse();
        r.setId(a.getId());
        r.setAccountNumber(a.getAccountNumber());
        r.setUserId(a.getUserId());
        r.setAccountHolderName(a.getAccountHolderName());
        r.setEmail(a.getEmail());
        r.setPhone(a.getPhone());
        r.setAccountType(a.getAccountType());
        r.setStatus(a.getStatus());
        r.setBalance(a.getBalance());
        r.setDailyTransactionLimit(a.getDailyTransactionLimit());
        r.setDailyTransferred(a.getDailyTransferred());
        r.setCreatedAt(a.getCreatedAt());
        r.setUpdatedAt(a.getUpdatedAt());
        return r;
    }
}