package com.banking.notificationservice.service;

import com.banking.notificationservice.client.AuthServiceClient;
import com.banking.notificationservice.model.Notification;
import com.banking.notificationservice.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final AuthServiceClient authServiceClient;
    private final JavaMailSender mailSender;

    @Value("${banking.dev.log-otp:false}")
    private boolean logOtp;

    /**
     * Transaction completed — debit sender, credit receiver.
     */
    @KafkaListener(topics = "transaction.completed")
    public void consumeTransactionCompleted(
            @Payload Map<String, Object> payload) {
        try {
            Long userId = payload.get("userId") != null
                    ? ((Number) payload.get("userId")).longValue()
                    : null;
            String senderAccount = (String) payload
                    .get("senderAccountNumber");
            String receiverAccount = (String) payload
                    .get("receiverAccountNumber");
            String amount = payload.get("amount").toString();
            String transactionId = payload.get("transactionId").toString();

            saveNotification(
                    userId,
                    senderAccount,
                    "TRANSACTION_COMPLETED",
                    "DEBIT ALERT",
                    String.format("₹%s debited from account %s", amount, senderAccount),
                    transactionId
            );

            sendAlert(senderAccount, "DEBIT ALERT",
                    String.format("₹%s debited from account %s",
                            amount, senderAccount));

            sendAlert(receiverAccount, "CREDIT ALERT",
                    String.format("₹%s credited to account %s",
                            amount, receiverAccount));

        } catch (Exception e) {
            log.error("Error sending transaction notification: {}",
                    e.getMessage());
        }
    }


    @KafkaListener(topics = "fraud.detected")
    public void consumeFraudDetected(@Payload Map<String, Object> payload) {
        try {
            Long userId = toLong(payload.get("userId"));
            String accountNumber = (String) payload.get("accountNumber");
            String reason = (String) payload.get("reason");
            String transactionId = payload.get("transactionId") != null
                    ? payload.get("transactionId").toString() : null;

            notifyUser(userId, accountNumber, "ACCOUNT_BLOCKED", "Account blocked",
                    String.format("Your account %s has been blocked for security. "
                            + "Reason: %s. Please contact the bank.", accountNumber, reason),
                    transactionId);
        } catch (Exception e) {
            log.error("Error sending fraud alert: {}", e.getMessage());
        }
    }


    @KafkaListener(topics = "transaction.otp.generated")
    public void consumeOtpGenerated(@Payload Map<String, Object> payload) {
        try {
            Object userIdObj = payload.get("userId");
            Long userId = userIdObj == null ? null : Long.valueOf(userIdObj.toString());
            String accountNumber = (String) payload.get("accountNumber");
            String otp = (String) payload.get("otp");
            String transactionId = (String) payload.get("transactionId");
            Object amountObj = payload.get("amount");
            String amount = amountObj == null ? "0" : amountObj.toString();
            String reason = (String) payload.get("reason");

            if (userId == null || otp == null) {
                log.error("Invalid OTP event: userId={}, otp={}, tx={}",
                        userId, otp, transactionId);
                return;
            }

            log.info("OTP notification for user {} account {} tx {}", userId, accountNumber, transactionId);
            if (logOtp) {
                log.info("DEV ONLY - OTP for tx {}: {}", transactionId, otp);
            }

            String email;
            try {
                email = authServiceClient.getUserEmail(userId);
            } catch (Exception e) {
                log.warn("Could not fetch email for userId {}: {}", userId, e.getMessage());
                email = null;
            }

            if (email != null) {
                SimpleMailMessage message = new SimpleMailMessage();
                message.setTo(email);
                message.setSubject("Transaction OTP Verification");
                message.setText("Your OTP is: " + otp + "\n\n" +
                        "Transaction ID: " + transactionId + "\n" +
                        "Amount: ₹" + amount + "\n\n" +
                        "This OTP is valid for 5 minutes.");
                try {
                    mailSender.send(message);
                } catch (Exception e) {
                    log.warn("Mail send failed for tx {}: {}", transactionId, e.getMessage());
                }
            }

            saveNotification(userId, accountNumber, "OTP_REQUIRED",
                    "Transaction Verification Required",
                    String.format("Suspicious activity detected. Reason: %s. Transaction of ₹%s requires OTP verification.", reason, amount),
                    transactionId);
        } catch (Exception e) {
            log.error("Error sending OTP notification: {}", e.getMessage(), e);
        }
    }


    @KafkaListener(topics = "transaction.refunded")
    public void consumeTransactionRefunded(@Payload Map<String, Object> payload) {
        try {
            Long userId = toLong(payload.get("userId"));
            String senderAccount = (String) payload.get("senderAccountNumber");
            String amount = payload.get("amount").toString();
            String reason = (String) payload.get("reason");
            String transactionId = payload.get("transactionId") != null
                    ? payload.get("transactionId").toString() : null;

            notifyUser(userId, senderAccount, "REFUND_PROCESSED", "Refund processed",
                    String.format("Your transaction of ₹%s was cancelled. Reason: %s. "
                                    + "₹%s has been refunded to account %s.",
                            amount, reason, amount, senderAccount),
                    transactionId);
        } catch (Exception e) {
            log.error("Error sending refund notification: {}", e.getMessage());
        }
    }

    /**
     * Payment completed via Razorpay.
     */
    @KafkaListener(topics = "payment.completed")
    public void consumePaymentCompleted(
            @Payload Map<String, Object> payload) {
        try {
            String accountNumber = (String) payload.get("accountNumber");
            String amount = payload.get("amount").toString();

            sendAlert(accountNumber, "PAYMENT SUCCESSFUL",
                    String.format(
                            "Payment of ₹%s completed. " +
                                    "Razorpay ID: %s",
                            amount, payload.get("razorpayPaymentId")));

        } catch (Exception e) {
            log.error("Error sending payment notification: {}",
                    e.getMessage());
        }
    }

    /**
     * Payment failed via Razorpay.
     */
    @KafkaListener(topics = "payment.failed")
    public void consumePaymentFailed(
            @Payload Map<String, Object> payload) {
        try {
            String accountNumber = (String) payload.get("accountNumber");
            String amount = payload.get("amount").toString();

            sendAlert(accountNumber, "❌ PAYMENT FAILED",
                    String.format(
                            "Your payment of ₹%s could not be processed. " +
                                    "Please try again or contact support.",
                            amount));

        } catch (Exception e) {
            log.error("Error sending payment failure notification: {}",
                    e.getMessage());
        }
    }

    @KafkaListener(topics = "account.deposit.completed")
    public void consumeCashDeposit(@Payload Map<String, Object> payload) {
        try {
            Long userId = toLong(payload.get("userId"));
            String accountNumber = (String) payload.get("accountNumber");
            String amount = payload.get("amount").toString();
            String transactionId = payload.get("transactionId") != null
                    ? payload.get("transactionId").toString() : null;

            notifyUser(userId, accountNumber, "CASH_DEPOSIT", "Cash deposit received",
                    String.format("₹%s was deposited into your account %s.", amount, accountNumber),
                    transactionId);
        } catch (Exception e) {
            log.error("Error sending deposit notification: {}", e.getMessage());
        }
    }

    private void sendAlert(String accountNumber,
                           String subject,
                           String message) {
        log.info("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        log.info("NOTIFICATION SENT");
        log.info("Account : {}", accountNumber);
        log.info("Subject : {}", subject);
        log.info("Message : {}", message);
        log.info("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
    }

    /** Log + in-app notification + email. Skips the user parts if the event has no userId. */
    private void notifyUser(Long userId, String accountNumber, String type,
                            String subject, String message, String transactionId) {
        sendAlert(accountNumber, subject, message);

        if (userId == null) {
            log.warn("Event for account {} has no userId - skipping in-app notification and email",
                    accountNumber);
            return;
        }
        saveNotification(userId, accountNumber, type, subject, message, transactionId);
        sendEmail(userId, subject, message);
    }

    private void sendEmail(Long userId, String subject, String body) {
        try {
            String email = authServiceClient.getUserEmail(userId);
            if (email == null || email.isBlank()) return;

            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setTo(email);
            mail.setSubject(subject);
            mail.setText(body);
            mailSender.send(mail);
        } catch (Exception e) {
            log.warn("Could not email user {}: {}", userId, e.getMessage());
        }
    }

    private Long toLong(Object value) {
        return value == null ? null : Long.valueOf(value.toString());
    }

    private void saveNotification(
            Long userId,
            String accountNumber,
            String type,
            String subject,
            String message,
            String transactionId
    ) {
        Notification notification = Notification.builder()
                .userId(userId)
                .accountNumber(accountNumber)
                .type(type)
                .subject(subject)
                .message(message)
                .transactionId(transactionId)
                .read(false)
                .createdAt(LocalDateTime.now())
                .build();

        notificationRepository.save(notification);
    }
}
