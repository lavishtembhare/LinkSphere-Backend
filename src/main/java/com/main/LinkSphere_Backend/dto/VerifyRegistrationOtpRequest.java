package com.main.LinkSphere_Backend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class VerifyRegistrationOtpRequest {
    @NotBlank
    private String username;
    @NotBlank
    private String otp;
}