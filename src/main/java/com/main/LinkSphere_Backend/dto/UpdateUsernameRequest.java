package com.main.LinkSphere_Backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class UpdateUsernameRequest {
    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9_.-]{3,30}", message = "must be 3-30 letters, digits, dots, dashes or underscores")
    private String newUsername;

    public void setNewUsername(String newUsername) {
        this.newUsername = newUsername == null ? null : newUsername.trim();
    }
}