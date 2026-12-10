package com.banking.accountservice.service;

import com.banking.accountservice.client.AuthServiceClient;
import com.banking.accountservice.dto.AccountResponse;
import com.banking.accountservice.dto.CreateAccountRequest;
import com.banking.accountservice.model.Account;
import com.banking.accountservice.model.AccountStatus;
import com.banking.accountservice.model.AccountType;
import com.banking.accountservice.repository.AccountRepository;
import com.banking.accountservice.security.BearerToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountService {

    private final AccountRepository accountRepository;
    private static SecureRandom secureRandom = new SecureRandom();
    private final AuthServiceClient authServiceClient;

    @Transactional
    public AccountResponse createAccount(CreateAccountRequest request) {

        Long userId = (Long) SecurityContextHolder
                .getContext().getAuthentication().getPrincipal();

        if (request.getAccountType() == AccountType.FIXED_DEPOSIT) {
            throw new IllegalArgumentException("Fixed deposits cannot be opened as a regular account");
        }

        // One account of each type per customer
        if (accountRepository.existsByUserIdAndAccountType(userId, request.getAccountType())) {
            throw new IllegalStateException(
                    "You already have a " + request.getAccountType() + " account");
        }

        // Identity and KYC come from the customer's verified profile, never from the form
        Map<String, Object> profile;
        try {
            profile = authServiceClient.getMyProfile(BearerToken.current());
        } catch (feign.FeignException e) {
            log.error("Profile lookup failed for user {} (HTTP {}): {}",
                    userId, e.status(), e.getMessage(), e);
            throw new IllegalStateException("Unable to verify KYC status (auth-service returned HTTP "
                    + e.status() + "). Try again.");
        } catch (Exception e) {
            log.error("Profile lookup failed for user {}", userId, e);
            throw new IllegalStateException("Unable to verify KYC status. Try again.");
        }

        if (!"FULL_KYC".equals(profile.get("kycStatus"))) {
            throw new IllegalStateException(
                    "KYC not completed. Complete KYC before opening an account.");
        }

        Account account = new Account();
        account.setUserId(userId);
        account.setAccountHolderName((String) profile.get("name"));
        account.setEmail((String) profile.get("email"));
        String phone = (String) profile.get("phone");
        account.setPhone(phone != null ? phone : "");
        account.setAccountType(request.getAccountType());
        account.setStatus(AccountStatus.ACTIVE);
        account.setBalance(BigDecimal.ZERO);              // accounts always open empty
        account.setAccountNumber(generateAccountNumber());
        account.setDailyTransactionLimit(
                request.getAccountType() == AccountType.SAVINGS
                        ? new BigDecimal("100000")
                        : new BigDecimal("500000"));

        Account saved = accountRepository.save(account);
        log.info("Account created: {} ({}) for user {}",
                saved.getAccountNumber(), saved.getAccountType(), userId);
        return mapToResponse(saved);
    }

    public List<AccountResponse> getAccounts() {

        Long userId = (Long) SecurityContextHolder
                .getContext()
                .getAuthentication()
                .getPrincipal();

        return accountRepository.findByUserId(userId)
                .stream()
                .map(this::mapToResponse)
                .toList();
    }

    public AccountResponse getAccount(String accountNumber) {
        Account account = findByAccountNumber(accountNumber);
        return mapToResponse(account);
    }


    public BigDecimal getBalance(String accountNumber) {
        return findByAccountNumber(accountNumber).getBalance();
    }


    @Transactional
    public void blockAccount(String accountNumber) {
        log.info("Blocking account: {}", accountNumber);
        Account account = findByAccountNumber(accountNumber);
        account.setStatus(AccountStatus.BLOCKED);
        accountRepository.save(account);
        log.info("Account blocked: {}", accountNumber);
    }


    @Transactional
    public void deductBalance(String accountNumber, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        log.info("Deducting {} from account: {}", amount, accountNumber);
        Account account = findByAccountNumber(accountNumber);
        resetDailyCounterIfNeeded(account);

        BigDecimal projected = account.getDailyTransferred().add(amount);
        if (projected.compareTo(account.getDailyTransactionLimit()) > 0) {
            throw new RuntimeException(
                    "Daily transaction limit exceeded. Limit: "
                            + account.getDailyTransactionLimit()
                            + ", Already transferred today: "
                            + account.getDailyTransferred()
                            + ", Attempted: " + amount);
        }

        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new RuntimeException("Account is not active: " + accountNumber);
        }

        if (account.getBalance().compareTo(amount) < 0) {
            throw new RuntimeException("Insufficient balance");
        }

        account.setBalance(account.getBalance().subtract(amount));
        account.setDailyTransferred(projected);
        accountRepository.save(account);
        log.info("Balance deducted. New balance: {}", account.getBalance());
    }

    private void resetDailyCounterIfNeeded(Account account) {
        LocalDate today = LocalDate.now();
        if (!today.equals(account.getLastResetDate())) {
            account.setDailyTransferred(BigDecimal.ZERO);
            account.setLastResetDate(today);
        }
    }


    @Transactional
    public void creditBalance(String accountNumber, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        log.info("Crediting {} to account: {}", amount, accountNumber);
        Account account = findByAccountNumber(accountNumber);
        account.setBalance(account.getBalance().add(amount));
        accountRepository.save(account);
        log.info("Balance credited. New balance: {}", account.getBalance());
    }


    @KafkaListener(topics = "transaction.completed")
    public void consumeTransactionCompleted(
            @Payload Map<String, Object> payload) {
        try {
            String receiverAccount = (String) payload.get("receiverAccountNumber");
            BigDecimal amount = new BigDecimal(payload.get("amount").toString());

            log.info("Crediting account: {} amount: {}", receiverAccount, amount);
            creditBalance(receiverAccount, amount);
        } catch (Exception e) {
            log.error("Error crediting account: {}", e.getMessage());
        }
    }


    @KafkaListener(topics = "fraud.detected")
    public void consumeFraudDetected(
            @Payload Map<String, Object> payload) {
        try {
            String accountNumber = (String) payload.get("accountNumber");
            log.info("Fraud detected — blocking account: {}", accountNumber);
            blockAccount(accountNumber);
        } catch (Exception e) {
            log.error("Error blocking account: {}", e.getMessage());
        }
    }


    private String generateAccountNumber() {
        String accountNumber;

        do {
            long number = secureRandom.nextLong(1_000_000_000_000L);

            accountNumber = String.format("%012d", number);

        } while (accountRepository.existsByAccountNumber(accountNumber));

        return accountNumber;
    }

    private Account findByAccountNumber(String accountNumber) {
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseThrow(() -> new RuntimeException(
                        "Account not found: " + accountNumber));
    }

    private AccountResponse mapToResponse(Account account) {
        AccountResponse response = new AccountResponse();
        response.setId(account.getId());
        response.setUserId(account.getUserId());
        response.setAccountNumber(account.getAccountNumber());
        response.setAccountHolderName(account.getAccountHolderName());
        response.setEmail(account.getEmail());
        response.setPhone(account.getPhone());
        response.setAccountType(account.getAccountType());
        response.setStatus(account.getStatus());
        response.setBalance(account.getBalance());
        response.setDailyTransactionLimit(account.getDailyTransactionLimit());
        response.setCreatedAt(account.getCreatedAt());
        return response;
    }
}
