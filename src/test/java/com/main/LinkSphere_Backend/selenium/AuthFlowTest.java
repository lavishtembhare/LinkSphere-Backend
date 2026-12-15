package com.main.LinkSphere_Backend.selenium;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Registration, OTP, login, refresh, logout, password reset and profile guards. */
class AuthFlowTest extends SeleniumBase {

    private static final String PUB = "/api/auth/public";
    private static final String GENERIC_FORGOT = "If that account exists, a verification code has been sent to its registered email.";

    private static Map<String, Object> reg(String username, String email, String password) {
        Map<String, Object> m = new HashMap<>();
        if (username != null) m.put("username", username);
        if (email != null) m.put("email", email);
        if (password != null) m.put("password", password);
        return m;
    }

    // ------------------------------------------------------------------ registration validation

    static Stream<Arguments> badRegistrations() {
        String ok = "selenium_" + rnd();
        String mail = ok + "@example.invalid";
        String pw = "Passw0rd!x";
        return Stream.of(
                Arguments.of("missing username", reg(null, mail, pw), "username"),
                Arguments.of("blank username", reg("", mail, pw), "username"),
                Arguments.of("2-char username", reg("ab", mail, pw), "username"),
                Arguments.of("31-char username", reg("a".repeat(31), mail, pw), "username"),
                Arguments.of("space in username", reg("bad user", mail, pw), "username"),
                Arguments.of("SQL injection username", reg("' OR '1'='1", mail, pw), "username"),
                Arguments.of("script tag username", reg("<script>alert(1)</script>", mail, pw), "username"),
                Arguments.of("missing email", reg(ok, null, pw), "email"),
                Arguments.of("malformed email", reg(ok, "not-an-email", pw), "email"),
                Arguments.of("missing password", reg(ok, mail, null), "password"),
                Arguments.of("7-char password", reg(ok, mail, "1234567"), "password"),
                Arguments.of("73-char password", reg(ok, mail, "p".repeat(73)), "password"));
    }

    @ParameterizedTest(name = "register rejects {0}")
    @MethodSource("badRegistrations")
    void registerRejectsInvalidInput(String label, Map<String, Object> payload, String field) {
        Resp r = api("POST", PUB + "/register", payload, null);
        assertEquals(400, r.status(), r.body());
        assertTrue(r.message().startsWith(field + " "), r.message());
    }

    @Test
    void emptyJsonBodyIsRejected() {
        assertEquals(400, api("POST", PUB + "/register", "{}", null).status());
        assertEquals(400, api("POST", PUB + "/login", "{}", null).status());
    }

    @Test
    void malformedJsonIsRejectedWithoutLeakingInternals() {
        Resp r = raw("POST", PUB + "/login", "{not json", "application/json", null);
        assertEquals(400, r.status());
        assertFalse(r.body().contains("Exception") || r.body().contains("org.springframework"), r.body());
    }

    @Test
    void wrongContentTypeAndMethodAreRejected() {
        assertEquals(415, raw("POST", PUB + "/login", "username=a&password=b", "text/plain", null).status());
        assertEquals(405, get(PUB + "/login", null).status());
    }

    // ------------------------------------------------------------------ pending registration lifecycle

    @Test
    void unverifiedAccountLifecycle() {
        String u = "selenium_" + rnd();
        String email = u + "@example.invalid";
        String pw = "Passw0rd!" + rnd();

        assertEquals(200, api("POST", PUB + "/register", reg(u, email, pw), null).status());

        // cannot log in before verifying the email
        Resp login = api("POST", PUB + "/login", Map.of("username", u, "password", pw), null);
        assertEquals(403, login.status());
        assertEquals("Please verify your email address before logging in.", login.message());

        // same registrant retrying immediately hits the resend cooldown
        Resp again = api("POST", PUB + "/register", reg(u, email, pw), null);
        assertEquals(400, again.status());
        assertEquals("Please wait 60 seconds before requesting another code.", again.message());

        // someone else cannot take over a pending registration
        Resp hijack = api("POST", PUB + "/register", reg(u, email, "Other-" + pw), null);
        assertEquals(409, hijack.status());
        assertTrue(hijack.message().contains("awaiting verification"), hijack.message());

        // the pending email is reserved
        Resp dupMail = api("POST", PUB + "/register", reg("selenium_" + rnd(), email, pw), null);
        assertEquals(409, dupMail.status());
        assertEquals("An account with that email address already exists.", dupMail.message());

        // resend is rate limited too
        Resp resend = api("POST", PUB + "/resend-otp", Map.of("username", u), null);
        assertEquals(400, resend.status());
        assertEquals("Please wait 60 seconds before requesting another code.", resend.message());

        // OTP brute force lockout after 5 wrong guesses
        for (int i = 1; i <= 4; i++) {
            Resp bad = api("POST", PUB + "/verify-otp", Map.of("username", u, "otp", "000000"), null);
            assertEquals(400, bad.status());
            assertEquals("Incorrect verification code. " + (5 - i) + " attempt(s) remaining.", bad.message());
        }
        for (int i = 0; i < 2; i++) {
            Resp locked = api("POST", PUB + "/verify-otp", Map.of("username", u, "otp", "000000"), null);
            assertEquals(400, locked.status());
            assertEquals("Too many failed attempts. Please request a new code.", locked.message());
        }

        // forgot-password answers identically for an existing and a non-existing account
        Resp known = api("POST", PUB + "/forgot-password", Map.of("username", u), null);
        Resp unknown = api("POST", PUB + "/forgot-password", Map.of("username", "nobody_" + rnd()), null);
        assertEquals(200, known.status());
        assertEquals(200, unknown.status());
        assertEquals(GENERIC_FORGOT, known.message());
        assertEquals(known.message(), unknown.message());
    }

    @Test
    void verifyOtpForUnknownUserIsAClientError() {
        // UsernameNotFoundException has no handler in GlobalExceptionHandler: this guards against a 500
        Resp r = api("POST", PUB + "/verify-otp", Map.of("username", "nobody_" + rnd(), "otp", "123456"), null);
        assertTrue(r.status() >= 400 && r.status() < 500, "status=" + r.status() + " body=" + r.body());
    }

    // ------------------------------------------------------------------ login

    @Test
    void loginRejectsBlankFields() {
        Resp r = api("POST", PUB + "/login", Map.of("username", "", "password", ""), null);
        assertEquals(400, r.status());
        assertTrue(r.message().contains("must not be blank"), r.message());
    }

    @Test
    void loginWithUnknownUserOrInjectionGivesGenericUnauthorized() {
        for (String user : new String[]{"nobody_" + rnd(), "admin' --", "' OR '1'='1"}) {
            Resp r = api("POST", PUB + "/login", Map.of("username", user, "password", "whatever123"), null);
            assertEquals(401, r.status(), user);
            assertEquals("Invalid username or password.", r.message());
        }
    }

    // ------------------------------------------------------------------ password reset

    @Test
    void forgotPasswordValidatesInputAndDoesNotRevealAccounts() {
        assertEquals(400, api("POST", PUB + "/forgot-password", Map.of("username", ""), null).status());
        Resp r = api("POST", PUB + "/forgot-password", Map.of("username", "nobody_" + rnd()), null);
        assertEquals(200, r.status());
        assertEquals(GENERIC_FORGOT, r.message());
    }

    @Test
    void resetFlowRejectsBogusInput() {
        Resp otp = api("POST", PUB + "/forgot-password/verify-otp", Map.of("username", "nobody_" + rnd(), "otp", "123456"), null);
        assertEquals(400, otp.status());
        assertEquals("Incorrect verification code.", otp.message());

        Resp bogus = api("POST", PUB + "/reset-password", Map.of("resetToken", "not-a-token", "newPassword", "Passw0rd!x"), null);
        assertEquals(400, bogus.status());
        assertEquals("Invalid or expired reset token.", bogus.message());

        assertEquals(400, api("POST", PUB + "/reset-password", Map.of("resetToken", "", "newPassword", "Passw0rd!x"), null).status());
        Resp weak = api("POST", PUB + "/reset-password", Map.of("resetToken", "x", "newPassword", "short"), null);
        assertEquals(400, weak.status());
        assertTrue(weak.message().startsWith("newPassword "), weak.message());
    }

    // ------------------------------------------------------------------ refresh / logout without an account

    @Test
    void refreshRequiresARealRefreshToken() {
        Resp missing = raw("POST", PUB + "/refresh", null, null, null);
        assertEquals(403, missing.status());
        assertTrue(missing.message().contains("Refresh token missing"), missing.message());

        Resp bogus = raw("POST", PUB + "/refresh", null, null, "Bearer " + rnd());
        assertEquals(403, bogus.status());
        assertEquals("Refresh token is not in database.", bogus.message());
    }

    @Test
    void accessTokenCannotBeUsedAsRefreshToken() {
        requireCreds();
        Resp r = raw("POST", PUB + "/refresh", null, null, "Bearer " + token());
        assertEquals(403, r.status());
        assertEquals("Refresh token is not in database.", r.message());
    }

    @Test
    void logoutIsIdempotent() {
        Resp none = raw("POST", PUB + "/logout", null, null, null);
        Resp bogus = raw("POST", PUB + "/logout", null, null, "Bearer " + rnd());
        assertEquals(200, none.status());
        assertEquals(200, bogus.status());
        assertEquals("Logged out successfully.", bogus.message());
    }

    // ------------------------------------------------------------------ sessions (need a verified account)

    @Test
    void loginReturnsAUsableJwtPair() throws Exception {
        requireCreds();
        Tokens t = login(USER, PASS);
        String[] parts = t.access().split("\\.");
        assertEquals(3, parts.length);
        assertFalse(t.refresh().isBlank());
        JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertEquals(USER, claims.path("sub").asText());
        assertTrue(claims.path("exp").asLong() > claims.path("iat").asLong());
        Resp mine = get("/api/urls/myurls", t.access());
        assertEquals(200, mine.status());
        assertTrue(mine.json().isArray());
    }

    @Test
    void wrongPasswordAndUnknownUserLookIdentical() {
        requireCreds();
        Resp wrong = api("POST", PUB + "/login", Map.of("username", USER, "password", PASS + "-wrong"), null);
        Resp unknown = api("POST", PUB + "/login", Map.of("username", "nobody_" + rnd(), "password", PASS), null);
        assertEquals(401, wrong.status());
        assertEquals(401, unknown.status());
        assertEquals(unknown.message(), wrong.message());
    }

    @Test
    void refreshRotatesTheAccessTokenAndRetiresTheOldOne() {
        requireCreds();
        sleep(1100); // JWT iat/exp have 1s resolution; make sure the tokens differ
        Tokens t = login(USER, PASS);
        sleep(1100);
        Resp ref = raw("POST", PUB + "/refresh", null, null, "Bearer " + t.refresh());
        assertEquals(200, ref.status(), ref.body());
        String fresh = ref.json().path("token").asText();
        assertNotEquals(t.access(), fresh);
        assertEquals(401, get("/api/urls/myurls", t.access()).status());
        assertEquals(200, get("/api/urls/myurls", fresh).status());
    }

    @Test
    void logoutKillsBothTokens() {
        requireCreds();
        sleep(1100);
        Tokens t = login(USER, PASS);
        assertEquals(200, get("/api/urls/myurls", t.access()).status());

        Resp out = raw("POST", PUB + "/logout", null, null, "Bearer " + t.refresh());
        assertEquals(200, out.status());
        assertEquals("Logged out successfully.", out.message());

        Resp again = raw("POST", PUB + "/refresh", null, null, "Bearer " + t.refresh());
        assertEquals(403, again.status());
        assertEquals("This session was logged out. Please sign in again.", again.message());
        assertEquals(401, get("/api/urls/myurls", t.access()).status());
    }

    // ------------------------------------------------------------------ profile guards (never change the account)

    @Test
    void profileEndpointsValidateInputAndCheckThePassword() {
        requireCreds();
        String t = token();

        Resp badName = api("PATCH", "/api/users/username", Map.of("newUsername", "no good!"), t);
        assertEquals(400, badName.status());
        assertTrue(badName.message().startsWith("newUsername "), badName.message());

        Resp sameName = api("PATCH", "/api/users/username", Map.of("newUsername", USER), t);
        assertEquals(409, sameName.status());
        assertEquals("That's already your current username.", sameName.message());

        Resp badMail = api("PATCH", "/api/users/email", Map.of("newEmail", "nope", "password", PASS), t);
        assertEquals(400, badMail.status());
        assertTrue(badMail.message().startsWith("newEmail "), badMail.message());

        Resp wrongPwMail = api("PATCH", "/api/users/email", Map.of("newEmail", "x_" + rnd() + "@example.invalid", "password", PASS + "-wrong"), t);
        assertEquals(401, wrongPwMail.status());
        assertEquals("Incorrect password.", wrongPwMail.message());

        assertEquals(400, api("POST", "/api/users/delete-account", Map.of("password", ""), t).status());
        Resp wrongPwDelete = api("POST", "/api/users/delete-account", Map.of("password", PASS + "-wrong"), t);
        assertEquals(401, wrongPwDelete.status());
        assertEquals("Incorrect password.", wrongPwDelete.message());
    }
}