package com.playly.core.wallet;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static com.playly.core.security.CurrentUser.userId;

@RestController
@RequestMapping("/api/v1/me/wallet")
class WalletApi {
    record PromoRequest(@NotBlank @Size(max = 64) String code) {}

    private final Wallets wallets;

    WalletApi(Wallets wallets) {
        this.wallets = wallets;
    }

    @GetMapping
    Wallets.Wallet get(@AuthenticationPrincipal Jwt jwt) {
        return wallets.get(userId(jwt));
    }

    @PostMapping("/daily-bonus")
    Wallets.Wallet claim(@AuthenticationPrincipal Jwt jwt) {
        return wallets.claim(userId(jwt));
    }

    @PostMapping("/promo")
    Wallets.Redemption redeem(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PromoRequest body) {
        return wallets.redeem(userId(jwt), body.code());
    }
}
