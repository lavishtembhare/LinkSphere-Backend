package com.main.LinkSphere_Backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class VerifyResetOtpRequest {
    @NotBlank
    @JsonAlias("username")
    private String usernameOrEmail;
    @NotBlank
    private String otp;
}