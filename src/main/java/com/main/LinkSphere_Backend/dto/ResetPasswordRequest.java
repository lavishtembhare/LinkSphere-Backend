package com.main.LinkSphere_Backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ResetPasswordRequest {
    @NotBlank
    private String resetToken;
    @NotBlank
    @Size(min = 8, max = 72)
    private String newPassword;
}