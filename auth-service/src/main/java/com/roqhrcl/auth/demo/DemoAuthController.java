package com.roqhrcl.auth.demo;

import com.roqhrcl.auth.token.TokenIssuer;
import com.roqhrcl.common.error.BusinessException;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@Profile("demo")
@RestController
@RequestMapping("/api/auth")
class DemoAuthController {

    private final TokenIssuer tokenIssuer;

    DemoAuthController(TokenIssuer tokenIssuer) {
        this.tokenIssuer = tokenIssuer;
    }

    @GetMapping("/demo-accounts")
    List<DemoAccount.View> accounts() {
        return DemoAccount.views();
    }

    @PostMapping("/demo-login")
    DemoLoginResponse login(@RequestBody JsonNode request) {
        if (request == null || !request.isObject() || request.size() != 1
                || !request.has("account") || !request.get("account").isString()) {
            throw new BusinessException(AuthErrorCode.INVALID_DEMO_ACCOUNT);
        }
        DemoAccount account = DemoAccount.fromKey(request.get("account").asString())
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_DEMO_ACCOUNT));
        String accessToken = tokenIssuer.issueAccessToken(account.userId());
        return new DemoLoginResponse(accessToken, "Bearer", tokenIssuer.accessTokenTtlSeconds(), account.view());
    }

    record DemoLoginResponse(String accessToken, String tokenType, long expiresIn, DemoAccount.View account) {}
}
