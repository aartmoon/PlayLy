package com.playly.core.auth;

import com.playly.core.web.ApiProblem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
class AuthMail {
    private static final Logger log = LoggerFactory.getLogger(AuthMail.class);

    private final JavaMailSender sender;
    private final String from;

    AuthMail(JavaMailSender sender, @Value("${playly.auth.mail-from}") String from) {
        this.sender = sender;
        this.from = from;
    }

    void sendCode(String email, String code) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject("Код входа в PlayLy");
        message.setText("""
                Код входа в PlayLy: %s

                Он действует 10 минут. Введите его в приложении.
                Если вы не запрашивали код, проигнорируйте это письмо.
                """.formatted(code));
        try {
            sender.send(message);
        } catch (MailException failure) {
            log.warn("Could not submit PlayLy sign-in email ({})", failure.getClass().getSimpleName());
            throw new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_DELIVERY_UNAVAILABLE",
                    "Could not send a sign-in code. Try again later.");
        }
    }
}
