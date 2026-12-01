package com.example.desporto24.security;

import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Admin privileges are checked in the database on each request.
 * A JWT issued before role revocation must not retain administrative access.
 */
@Component("adminCurrentRoleGuard")
@RequiredArgsConstructor
public class AdminCurrentRoleGuard {
    private final ProfileRepository profiles;
    /**
     * When on, admin and super-admin access also needs two-step verification (TOTP) enabled on the
     * account, so a stolen password alone never opens the admin area. Off until every admin has it.
     */
    @org.springframework.beans.factory.annotation.Value("${desporto.admin.require-mfa:false}")
    private boolean requireMfa;

    public boolean admin(Authentication authentication) {
        return hasRole(authentication, false);
    }

    public boolean superAdmin(Authentication authentication) {
        return hasRole(authentication, true);
    }

    private boolean hasRole(Authentication authentication, boolean superOnly) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getName() == null || authentication.getName().isBlank()) return false;
        return profiles.findUserByUsernameIgnoreCase(authentication.getName())
                .filter(profile -> !requireMfa || hasMfa(profile))
                .filter(profile -> Boolean.TRUE.equals(profile.getEnabled())
                        && Boolean.TRUE.equals(profile.getNotLocked())
                        && profile.getModerationSuspendedAt() == null
                        && (superOnly ? "ROLE_SUPER_ADMIN".equals(profile.getRole())
                        : ("ROLE_ADMIN".equals(profile.getRole())
                           || "ROLE_SUPER_ADMIN".equals(profile.getRole()))))
                .isPresent();
    }

    static boolean hasMfa(Profile profile) {
        return Boolean.TRUE.equals(profile.getMFA())
                && profile.getMfaSecret() != null && !profile.getMfaSecret().isBlank();
    }
}
