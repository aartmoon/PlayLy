package com.playly.core.auth;

import com.playly.core.web.ApiProblem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
class AuthApi {
    record CodeRequest(@NotBlank @Email @Size(max = 254) String email) {
        CodeRequest {
            if (email != null) email = email.strip();
        }
    }

    record CodeChallenge(UUID challengeId, int resendAfterSeconds) {}
    record Verification(@NotNull UUID challengeId, @NotNull @Pattern(regexp = "[0-9]{6}") String code) {}

    record Refresh(@NotNull @Size(min = 1, max = 2048) String refreshToken) {}
    private final AuthService auth;
    private final RefreshSessions sessions;
    private final AuthRateLimit rateLimit;

    AuthApi(AuthService auth, RefreshSessions sessions, AuthRateLimit rateLimit) {
        this.auth = auth;
        this.sessions = sessions;
        this.rateLimit = rateLimit;
    }

    @PostMapping("/email/code")
    ResponseEntity<CodeChallenge> requestCode(@Valid @RequestBody CodeRequest body, HttpServletRequest request) {
        rateLimit.check(request.getRemoteAddr());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new CodeChallenge(auth.sendCode(body.email()), 60));
    }

    @PostMapping("/email/verify")
    ResponseEntity<AuthService.EmailSession> verifyCode(@Valid @RequestBody Verification body, HttpServletRequest request) {
        rateLimit.check(request.getRemoteAddr());
        var session = auth.verify(body.challengeId(), body.code()).orElseThrow(() ->
                new ApiProblem(HttpStatus.UNAUTHORIZED, "INVALID_EMAIL_CODE", "Invalid or expired email code"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session);
    }

    @PostMapping("/refresh")
    ResponseEntity<RefreshSessions.Tokens> refresh(@Valid @RequestBody Refresh body, HttpServletRequest request) {
        rateLimit.check(request.getRemoteAddr());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.refresh(body.refreshToken()));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@Valid @RequestBody Refresh body, HttpServletRequest request) {
        rateLimit.check(request.getRemoteAddr());
        sessions.logout(body.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
