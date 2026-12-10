package com.banking.transactionservice.service;

import com.banking.transactionservice.dto.AdminTransactionResponse;
import com.banking.transactionservice.model.Transaction;
import com.banking.transactionservice.model.TransactionStatus;
import com.banking.transactionservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.banking.transactionservice.client.AccountServiceClient;
import com.banking.transactionservice.dto.AccountDto;
import com.banking.transactionservice.dto.CashDepositRequest;
import com.banking.transactionservice.model.TransactionType;
import org.springframework.kafka.core.KafkaTemplate;
import java.util.HashMap;
import java.util.UUID;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminTransactionService {

    private final TransactionRepository transactionRepository;
    private final TransactionService transactionService;
    private final AuditLogService auditLogService;

    private final AccountServiceClient accountServiceClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    private static final BigDecimal MAX_CASH_DEPOSIT = new BigDecimal("1000000");
    private static final String CASH_SOURCE = "CASH-DEPOSIT";

    public Map<String, Object> search(LocalDateTime from, LocalDateTime to,
                                      TransactionStatus status,
                                      BigDecimal minAmount, BigDecimal maxAmount,
                                      String accountNumber,
                                      int page, int size) {
        Pageable p = PageRequest.of(page, size,
                Sort.by("createdAt").descending());

        Page<Transaction> result = transactionRepository.adminSearch(
                from, to, status, minAmount, maxAmount, accountNumber, p);

        return Map.of(
                "content", result.getContent().stream().map(this::map).toList(),
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "page", page
        );
    }

    public AdminTransactionResponse get(String id) {
        return map(find(id));
    }

    @Transactional
    public AdminTransactionResponse reverse(String id, String reason, Long actorId) {
        Transaction t = find(id);

        if (t.getType() == TransactionType.DEPOSIT) {
            throw new IllegalStateException("Cash deposits cannot be reversed here");
        }

        if (t.getStatus() != TransactionStatus.COMPLETED) {
            throw new RuntimeException(
                    "Only COMPLETED transactions can be reversed. Current status: "
                            + t.getStatus());
        }
        String before = "status=" + t.getStatus();
        transactionService.adminReverse(t, reason);
        auditLogService.log(actorId, "admin", "REVERSE_TXN",
                "TRANSACTION", id, before, "status=REVERSED reason=" + reason, null);

        return map(transactionRepository.findById(id).orElseThrow());
    }

    /** Cash handed over at the bank: the only way money enters an account from outside. */
    @Transactional
    public AdminTransactionResponse cashDeposit(CashDepositRequest req, Long actorId) {
        BigDecimal amount = req.getAmount();
        if (amount.compareTo(MAX_CASH_DEPOSIT) > 0) {
            throw new IllegalArgumentException(
                    "Single cash deposit limit is " + MAX_CASH_DEPOSIT.toPlainString());
        }

        AccountDto account;
        try {
            account = accountServiceClient.getAccount(req.getAccountNumber());
        } catch (Exception e) {
            throw new IllegalArgumentException("Account not found: " + req.getAccountNumber());
        }

        // Credits are fine on dormant accounts, but not on frozen, blocked or closed ones
        if (!"ACTIVE".equals(account.getStatus()) && !"DORMANT".equals(account.getStatus())) {
            throw new IllegalStateException(
                    "Cannot deposit into an account that is " + account.getStatus());
        }

        String note = req.getNote() == null ? "" : req.getNote().trim();
        String reference = (req.getReference() == null || req.getReference().isBlank())
                ? "DEP-" + UUID.randomUUID()
                : req.getReference().trim();

        // Save first: if the credit below fails, this whole transaction rolls back
        Transaction t = new Transaction();
        t.setUserId(account.getUserId());
        t.setSenderAccountNumber(CASH_SOURCE);
        t.setReceiverAccountNumber(account.getAccountNumber());
        t.setAmount(amount);
        t.setType(TransactionType.DEPOSIT);
        t.setStatus(TransactionStatus.COMPLETED);
        t.setDescription(note.isEmpty() ? "Cash deposit at branch" : "Cash deposit: " + note);
        t.setReferenceNumber(reference);
        t.setCompletedAt(LocalDateTime.now());
        Transaction saved = transactionRepository.save(t);

        accountServiceClient.creditBalance(account.getAccountNumber(), amount);

        auditLogService.log(actorId, "admin", "CASH_DEPOSIT", "ACCOUNT",
                account.getAccountNumber(), "n/a",
                "amount=" + amount + " ref=" + reference, null);

        Map<String, Object> event = new HashMap<>();
        event.put("userId", account.getUserId());
        event.put("accountNumber", account.getAccountNumber());
        event.put("amount", amount);
        event.put("transactionId", saved.getId());
        kafkaTemplate.send("account.deposit.completed", saved.getId(), event);

        return map(saved);
    }

    private Transaction find(String id) {
        return transactionRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Transaction not found: " + id));
    }

    private AdminTransactionResponse map(Transaction t) {
        AdminTransactionResponse r = new AdminTransactionResponse();
        r.setId(t.getId());
        r.setUserId(t.getUserId());
        r.setSenderAccountNumber(t.getSenderAccountNumber());
        r.setReceiverAccountNumber(t.getReceiverAccountNumber());
        r.setAmount(t.getAmount());
        r.setType(t.getType());
        r.setStatus(t.getStatus());
        r.setDescription(t.getDescription());
        r.setFailureReason(t.getFailureReason());
        r.setReferenceNumber(t.getReferenceNumber());
        r.setCreatedAt(t.getCreatedAt());
        r.setCompletedAt(t.getCompletedAt());
        return r;
    }
}