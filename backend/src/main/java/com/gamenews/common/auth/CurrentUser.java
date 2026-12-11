package com.gamenews.common.auth;

import com.gamenews.common.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

/** Converts authenticated JWT subjects to the account identifier used by domain services. */
public final class CurrentUser {
    private CurrentUser() {}

    public static long id(Jwt jwt) {
        Long id = optionalId(jwt);
        if (id == null) throw unauthenticated();
        return id;
    }

    public static Long optionalId(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) return null;
        try {
            long id = Long.parseLong(jwt.getSubject());
            return id > 0 ? id : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인 후 다시 시도해 주세요.");
    }
}
