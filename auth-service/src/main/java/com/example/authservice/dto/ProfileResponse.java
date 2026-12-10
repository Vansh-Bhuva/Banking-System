package com.example.authservice.dto;

import com.example.authservice.enums.KycStatus;
import com.example.authservice.enums.Role;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class ProfileResponse {
    private Long id;
    private String name;
    private String email;
    private Role role;
    private String phone;
    private KycStatus kycStatus;
    private Boolean blocked;
    private LocalDateTime kycSubmittedAt;
    private LocalDateTime kycVerifiedAt;
    private String kycRejectionReason;
}