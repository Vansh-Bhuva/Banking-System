package com.banking.transactionservice.service;

import com.banking.transactionservice.model.Transaction;
import com.banking.transactionservice.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
@RequiredArgsConstructor
public class TransactionEventConsumer {

    private static final long OTP_EXPIRY_MINUTES = 5;
    private static final String TRANSACTION_OTP_GENERATED_TOPIC = "transaction.otp.generated";

    private final TransactionRepository transactionRepository;
    private final RedisTemplate<String, String> redisTemplate;
    private final TransactionService transactionService;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    @KafkaListener(topics = "verification.required", groupId = "transaction-service")
    public void consumeVerificationRequired(@Payload Map<String, Object> payload) {
        Object txIdObj = payload.get("transactionId");
        if (txIdObj == null) return;

        String txId = txIdObj.toString();
        String accountNumber = (String) payload.get("accountNumber");
        Object amount = payload.get("amount");
        String reason = (String) payload.get("reason");

        log.warn("Verification required for tx {} — reason: {}", txId, reason);

        try {
            Transaction tx = transactionRepository.findById(txId).orElse(null);
            if (tx == null) {
                log.warn("Verification event for unknown tx {} — ignoring", txId);
                return;
            }

            String otp = String.format("%06d", secureRandom.nextInt(1_000_000));

            redisTemplate.opsForValue().set(
                    "verification:otp" + txId, otp, OTP_EXPIRY_MINUTES, TimeUnit.MINUTES);

            log.info("OTP generated for tx {}", txId);   // never log the OTP itself

            Map<String, Object> otpEvent = new HashMap<>();
            otpEvent.put("userId", tx.getUserId());
            otpEvent.put("accountNumber", accountNumber);
            otpEvent.put("otp", otp);
            otpEvent.put("transactionId", txId);
            otpEvent.put("amount", amount);
            otpEvent.put("reason", reason);

            kafkaTemplate.send(TRANSACTION_OTP_GENERATED_TOPIC, txId, otpEvent);
            log.info("OTP event published for tx {}", txId);
        } catch (Exception e) {
            log.error("Failed to generate OTP for tx {}: {}", txId, e.getMessage(), e);
        }
    }

    // The ONLY listener for fraud.check.clean
    @KafkaListener(topics = "fraud.check.clean", groupId = "transaction-service")
    public void consumeFraudClean(@Payload Map<String, Object> payload) {
        Object txIdObj = payload.get("transactionId");
        if (txIdObj == null) {
            log.warn("fraud.check.clean payload missing transactionId: {}", payload);
            return;
        }

        String txId = txIdObj.toString();
        log.info("Fraud check clean received for tx {}", txId);

        try {
            transactionService.processCleanResult(txId);
        } catch (Exception e) {
            log.error("Failed to complete tx {}: {}", txId, e.getMessage(), e);
        }
    }
}