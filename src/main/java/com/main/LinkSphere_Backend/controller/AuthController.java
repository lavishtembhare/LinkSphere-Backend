package com.main.LinkSphere_Backend.controller;

import com.main.LinkSphere_Backend.dto.*;
import com.main.LinkSphere_Backend.exception.TokenRefreshException;
import com.main.LinkSphere_Backend.models.RefreshToken;
import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.security.jwt.JwtUtils;
import com.main.LinkSphere_Backend.sevice.RefreshTokenService;
import com.main.LinkSphere_Backend.sevice.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth/public")
@AllArgsConstructor
public class AuthController {
    private UserService userService;
    private RefreshTokenService refreshTokenService;
    private JwtUtils jwtUtils;

    @PostMapping("/login")
    public ResponseEntity<?> loginUser(@Valid @RequestBody LoginRequest loginRequest) {
        return ResponseEntity.ok(userService.authenticateUser(loginRequest));
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerUser(@Valid @RequestBody RegisterRequest registerRequest) {
        User user = new User();
        user.setUsername(registerRequest.getUsername());
        user.setEmail(registerRequest.getEmail());
        user.setPassword(registerRequest.getPassword());
        user.setRole("ROLE_USER");
        userService.registerUser(user);
        return ResponseEntity.ok("Registration Successful");
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<?> verifyRegistrationOtp(@Valid @RequestBody VerifyRegistrationOtpRequest request) {
        userService.verifyRegistrationOtp(request.getUsername(), request.getOtp());
        return ResponseEntity.ok(Map.of("message", "Email verified successfully. You can now log in."));
    }

    @PostMapping("/resend-otp")
    public ResponseEntity<?> resendRegistrationOtp(@Valid @RequestBody ResendOtpRequest request) {
        userService.resendRegistrationOtp(request.getUsername());
        return ResponseEntity.ok(Map.of("message", "A new verification code has been sent to your email."));
    }

    @PostMapping("/refresh")
    public ResponseEntity<?> refreshAccessToken(HttpServletRequest request) {
        String requestRefreshToken = jwtUtils.getJwtFromHeader(request);
        if (requestRefreshToken == null) {
            throw new TokenRefreshException("Refresh token missing — provide it as 'Authorization: Bearer <refreshToken>'.");
        }

        RefreshToken refreshToken = refreshTokenService.findByToken(requestRefreshToken)
                .orElseThrow(() -> new TokenRefreshException("Refresh token is not in database."));

        refreshTokenService.verifyExpiration(refreshToken);

        User user = refreshToken.getUser();
        String newAccessToken = jwtUtils.generateTokenFromUsername(user.getUsername(), user.getRole());
        refreshTokenService.updateAccessToken(refreshToken, newAccessToken);

        return ResponseEntity.ok(Map.of("token", newAccessToken));
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpServletRequest request) {
        String requestRefreshToken = jwtUtils.getJwtFromHeader(request);
        if (requestRefreshToken != null) {
            refreshTokenService.logout(requestRefreshToken);
        }
        return ResponseEntity.ok(Map.of("message", "Logged out successfully."));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        userService.initiatePasswordReset(request.getUsername());
        return ResponseEntity.ok(Map.of("message", "If that account exists, a verification code has been sent to its registered email."));
    }

    @PostMapping("/forgot-password/verify-otp")
    public ResponseEntity<?> verifyResetOtp(@Valid @RequestBody VerifyResetOtpRequest request) {
        String resetToken = userService.verifyPasswordResetOtp(request.getUsernameOrEmail(), request.getOtp());
        return ResponseEntity.ok(Map.of("resetToken", resetToken));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        userService.resetPassword(request.getResetToken(), request.getNewPassword());
        return ResponseEntity.ok(Map.of("message", "Password reset successfully. Please log in with your new password."));
    }
}