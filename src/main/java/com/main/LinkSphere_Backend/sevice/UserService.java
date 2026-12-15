package com.main.LinkSphere_Backend.sevice;

import com.main.LinkSphere_Backend.dto.LoginRequest;
import com.main.LinkSphere_Backend.exception.DuplicateEmailException;
import com.main.LinkSphere_Backend.exception.DuplicateUsernameException;
import com.main.LinkSphere_Backend.exception.InvalidCredentialsException;
import com.main.LinkSphere_Backend.exception.OtpException;
import com.main.LinkSphere_Backend.models.OtpPurpose;
import com.main.LinkSphere_Backend.models.OtpVerification;
import com.main.LinkSphere_Backend.models.RefreshToken;
import com.main.LinkSphere_Backend.models.UrlMapping;
import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.repo.ClickEventRepository;
import com.main.LinkSphere_Backend.repo.OtpVerificationRepository;
import com.main.LinkSphere_Backend.repo.UrlMappingRepository;
import com.main.LinkSphere_Backend.repo.UserRepository;
import com.main.LinkSphere_Backend.security.jwt.JwtAuthenticationResponse;
import com.main.LinkSphere_Backend.security.jwt.JwtUtils;
import lombok.AllArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@AllArgsConstructor
public class UserService {
    private PasswordEncoder passwordEncoder;
    private UserRepository userRepository;
    private AuthenticationManager authenticationManager;
    private JwtUtils jwtUtils;
    private RefreshTokenService refreshTokenService;
    private OtpService otpService;
    private OtpVerificationRepository otpVerificationRepository;
    private UrlMappingRepository urlMappingRepository;
    private ClickEventRepository clickEventRepository;
    private UrlMappingService urlMappingService;

    @Transactional
    public User registerUser(User user) {
        String normalizedUsername = user.getUsername().trim();
        String normalizedEmail = user.getEmail().trim().toLowerCase();
        user.setUsername(normalizedUsername);
        user.setEmail(normalizedEmail);

        Optional<User> existing = userRepository.findByUsername(normalizedUsername);

        if (existing.isPresent()) {
            User existingUser = existing.get();
            if (existingUser.isEnabled()) {
                throw new DuplicateUsernameException("Username '" + normalizedUsername + "' is already taken.");
            }
            // while a code is still live, only someone who knows the original password may restart this registration
            boolean sameRegistrant = existingUser.getEmail().equalsIgnoreCase(normalizedEmail)
                    && passwordEncoder.matches(user.getPassword(), existingUser.getPassword());
            if (!sameRegistrant && otpService.hasLiveCode(existingUser, OtpPurpose.REGISTRATION)) {
                throw new DuplicateUsernameException("A registration for '" + normalizedUsername
                        + "' is awaiting verification. Try again in 10 minutes.");
            }
            if (!existingUser.getEmail().equalsIgnoreCase(normalizedEmail)
                    && userRepository.existsByEmail(normalizedEmail)) {
                throw new DuplicateEmailException("An account with that email address already exists.");
            }
            existingUser.setEmail(normalizedEmail);
            existingUser.setPassword(passwordEncoder.encode(user.getPassword()));
            User saved = userRepository.save(existingUser);
            otpService.generateAndSendOtp(saved, saved.getEmail(), OtpPurpose.REGISTRATION, "verifying your email address");
            return saved;
        }

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateEmailException("An account with that email address already exists.");
        }

        user.setPassword(passwordEncoder.encode(user.getPassword()));
        user.setEnabled(false);
        User saved;
        try {
            saved = userRepository.save(user);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateUsernameException("Username '" + normalizedUsername + "' is already taken.");
        }
        otpService.generateAndSendOtp(saved, saved.getEmail(), OtpPurpose.REGISTRATION, "verifying your email address");
        return saved;
    }

    @Transactional(noRollbackFor = OtpException.class)
    public void verifyRegistrationOtp(String usernameOrEmail, String otp) {
        User user = findByUsernameOrEmail(usernameOrEmail);
        if (user.isEnabled()) {
            throw new OtpException("This account is already verified — please log in.");
        }
        otpService.verifyOtp(user, OtpPurpose.REGISTRATION, otp);
        user.setEnabled(true);
        userRepository.save(user);
    }

    public void resendRegistrationOtp(String usernameOrEmail) {
        User user = findByUsernameOrEmail(usernameOrEmail);
        if (user.isEnabled()) {
            throw new OtpException("This account is already verified — please log in.");
        }
        otpService.generateAndSendOtp(user, user.getEmail(), OtpPurpose.REGISTRATION, "verifying your email address");
    }

    public JwtAuthenticationResponse authenticateUser(LoginRequest loginRequest) {
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginRequest.getUsername().trim(), loginRequest.getPassword()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        UserDetailsImpl userDetails = (UserDetailsImpl) authentication.getPrincipal();
        String jwt = jwtUtils.generateToken(userDetails);

        // Always look up by canonical username from UserDetails (works whether user logged in via username or email)
        User user = userRepository.findByUsername(userDetails.getUsername())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        RefreshToken refreshToken = refreshTokenService.createRefreshToken(user);
        refreshTokenService.updateAccessToken(refreshToken, jwt);

        return new JwtAuthenticationResponse(jwt, refreshToken.getToken());
    }

    public User findByUsername(String name) {
        return userRepository.findByUsername(name).orElseThrow(
                () -> new UsernameNotFoundException("User not Found")
        );
    }

    private User findByUsernameOrEmail(String identifier) {
        String trimmed = identifier.trim();
        return userRepository.findByUsernameOrEmail(trimmed, trimmed.toLowerCase())
                .orElseThrow(() -> new UsernameNotFoundException("User not Found"));
    }

    // ---------- Profile management ----------

    @Transactional
    public JwtAuthenticationResponse updateUsername(String currentUsername, String newUsername) {
        String trimmedNewUsername = newUsername.trim();
        if (currentUsername.equals(trimmedNewUsername)) {
            throw new DuplicateUsernameException("That's already your current username.");
        }
        if (userRepository.existsByUsername(trimmedNewUsername)) {
            throw new DuplicateUsernameException("Username '" + trimmedNewUsername + "' is already taken.");
        }

        User user = findByUsername(currentUsername);
        user.setUsername(trimmedNewUsername);
        userRepository.save(user);

        refreshTokenService.deleteAllForUser(user);
        RefreshToken refreshToken = refreshTokenService.createRefreshToken(user);
        String newAccessToken = jwtUtils.generateTokenFromUsername(trimmedNewUsername, user.getRole());
        refreshTokenService.updateAccessToken(refreshToken, newAccessToken);

        return new JwtAuthenticationResponse(newAccessToken, refreshToken.getToken());
    }

    public void requestEmailChange(String username, String newEmail) {
        User user = findByUsername(username);
        String normalizedNewEmail = newEmail.trim().toLowerCase();
        if (normalizedNewEmail.equalsIgnoreCase(user.getEmail())) {
            throw new OtpException("That's already your current email address.");
        }
        if (userRepository.existsByEmail(normalizedNewEmail)) {
            throw new OtpException("That email address is already in use.");
        }
        otpService.generateAndSendOtp(user, normalizedNewEmail, OtpPurpose.EMAIL_CHANGE, "changing your email address");
    }

    @Transactional(noRollbackFor = OtpException.class)
    public void confirmEmailChange(String username, String otp) {
        User user = findByUsername(username);
        OtpVerification record = otpService.verifyOtp(user, OtpPurpose.EMAIL_CHANGE, otp);
        user.setEmail(record.getTargetEmail());
        userRepository.save(user);
    }

    // ---------- Forgot password (no login required) ----------

    public void initiatePasswordReset(String usernameOrEmail) {
        String trimmed = usernameOrEmail.trim();
        userRepository.findByUsernameOrEmail(trimmed, trimmed.toLowerCase()).ifPresent(user ->
                otpService.generateAndSendOtp(user, user.getEmail(), OtpPurpose.PASSWORD_RESET, "resetting your password")
        );
    }

    public String verifyPasswordResetOtp(String usernameOrEmail, String otp) {
        String trimmed = usernameOrEmail.trim();
        User user = userRepository.findByUsernameOrEmail(trimmed, trimmed.toLowerCase())
                .orElseThrow(() -> new OtpException("Incorrect verification code."));
        OtpVerification record = otpService.verifyOtp(user, OtpPurpose.PASSWORD_RESET, otp);
        return record.getResetToken();
    }

    @Transactional
    public void resetPassword(String resetToken, String newPassword) {
        if (resetToken == null || resetToken.isBlank()) {
            throw new OtpException("Invalid or expired reset token.");
        }

        OtpVerification record = otpVerificationRepository
                .findByResetTokenAndPurpose(resetToken.trim(), OtpPurpose.PASSWORD_RESET)
                .orElseThrow(() -> new OtpException("Invalid or expired reset token."));

        if (!record.isVerified() || record.getExpiryDate().isBefore(LocalDateTime.now())) {
            throw new OtpException("Invalid or expired reset token.");
        }

        User user = record.getUser();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        refreshTokenService.deleteAllForUser(user);

        record.setResetToken(null);
        otpVerificationRepository.save(record);
    }

    // ---------- Account deletion ----------

    public void requestAccountDeletion(String username, String password) {
        User user = findByUsername(username);
        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw new InvalidCredentialsException("Incorrect password.");
        }
        otpService.generateAndSendOtp(user, user.getEmail(), OtpPurpose.ACCOUNT_DELETION, "confirming account deletion");
    }

    @Transactional(noRollbackFor = OtpException.class)
    public void confirmAccountDeletion(String username, String otp) {
        User user = findByUsername(username);
        otpService.verifyOtp(user, OtpPurpose.ACCOUNT_DELETION, otp);
        purgeUser(user);
    }

    // ---------- Password-confirmed actions (used by UserController) ----------

    @Transactional
    public void updateEmail(String username, String newEmail, String password) {
        User user = findByUsername(username);
        requirePassword(user, password);
        String normalized = newEmail.trim().toLowerCase();
        if (normalized.equalsIgnoreCase(user.getEmail())) {
            throw new DuplicateEmailException("That's already your current email address.");
        }
        if (userRepository.existsByEmail(normalized)) {
            throw new DuplicateEmailException("That email address is already in use.");
        }
        user.setEmail(normalized);
        userRepository.save(user);
    }

    @Transactional
    public void deleteAccount(String username, String password) {
        User user = findByUsername(username);
        requirePassword(user, password);
        purgeUser(user);
    }

    private void requirePassword(User user, String password) {
        if (password == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new InvalidCredentialsException("Incorrect password.");
        }
    }

    private void purgeUser(User user) {
        List<UrlMapping> urlMappings = urlMappingRepository.findByUser(user);
        for (UrlMapping mapping : urlMappings) {
            clickEventRepository.deleteByUrlMapping(mapping);
        }
        clickEventRepository.flush();

        urlMappingRepository.deleteAll(urlMappings);
        urlMappingRepository.flush();

        refreshTokenService.deleteAllForUser(user);
        otpVerificationRepository.deleteByUser(user);
        otpVerificationRepository.flush();

        userRepository.delete(user);
        userRepository.flush();

        urlMappings.forEach(m -> urlMappingService.evictFromCache(m.getShortUrl()));
    }
}