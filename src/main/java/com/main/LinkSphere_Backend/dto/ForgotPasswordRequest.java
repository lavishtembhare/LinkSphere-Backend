package com.main.LinkSphere_Backend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ForgotPasswordRequest {
    @NotBlank
    private String username;
    private String email;
    private String newPassword;
}