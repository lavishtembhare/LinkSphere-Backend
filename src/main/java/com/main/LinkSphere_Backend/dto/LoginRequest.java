package com.main.LinkSphere_Backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank
    @JsonAlias({"usernameOrEmail", "email"})
    private String username;
    @NotBlank
    private String password;
}