// dto/PasswordOtpRequest.java
package com.example.authservice.dto;

import jakarta.validation.constraints.Email;
import lombok.Data;

@Data
public class PasswordOtpRequest {
    @Email
    private String email;            // present -> forgot-password flow
    private String currentPassword;  // used only in the signed-in flow
}