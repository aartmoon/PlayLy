package com.playly.core.auth;

import com.playly.core.web.ApiProblem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
class AuthService {
    record EmailSession(RefreshSessions.Tokens tokens, UserRepository.Profile user) {}

    private final UserRepository users;
    private final RefreshSessions sessions;
    private final EmailCodes codes;
    private final AuthMail mail;
    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    AuthService(UserRepository users, RefreshSessions sessions, EmailCodes codes, AuthMail mail, SecretKey key) {
        this.users = users;
        this.sessions = sessions;
        this.codes = codes;
        this.mail = mail;
        this.key = key;
    }

    UUID sendCode(String address) {
        String email = address.strip().toLowerCase(Locale.ROOT);
        UUID id = UUID.randomUUID();
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        if (!codes.issue(email, id, digest(id, code))) {
            throw new ApiProblem(HttpStatus.TOO_MANY_REQUESTS, "EMAIL_CODE_RATE_LIMITED",
                    "Too many code requests for this address", codes.retryAfter(email));
        }
        mail.sendCode(email, code);
        return id;
    }

    @Transactional
    Optional<EmailSession> verify(UUID id, String code) {
        var attempt = codes.takeAttempt(id);
        if (attempt.isEmpty() || !MessageDigest.isEqual(attempt.get().digest(), digest(id, code))) {
            return Optional.empty();
        }
        codes.consume(id);
        var user = users.verifyEmail(attempt.get().email());
        return Optional.of(new EmailSession(sessions.issue(user.id()), user));
    }

    private byte[] digest(UUID id, String code) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(("playly-email-code:" + id + ":" + code).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException(error);
        }
    }
}
