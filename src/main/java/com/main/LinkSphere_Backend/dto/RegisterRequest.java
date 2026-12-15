package com.main.LinkSphere_Backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.Set;

@Data
public class RegisterRequest {
    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9_.-]{3,30}", message = "must be 3-30 letters, digits, dots, dashes or underscores")
    private String username;
    @NotBlank
    @Email
    private String email;
    private Set<String> role;
    @NotBlank
    @Size(min = 8, max = 72)
    private String password;

    public void setUsername(String username) {
        this.username = username == null ? null : username.trim();
    }

    public void setEmail(String email) {
        this.email = email == null ? null : email.trim();
    }
}