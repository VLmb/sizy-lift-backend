package com.sizylift.keycloak;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.browser.CookieAuthenticator;
import org.keycloak.authentication.authenticators.browser.CookieAuthenticatorFactory;
import org.keycloak.models.KeycloakSession;

/** Последний обязательный шаг после пароля и OTP. Метка живёт только в серверной сессии. */
public final class AdminVerified extends CookieAuthenticatorFactory {
    @Override public String getId() { return "sizy-admin-verified"; }
    @Override public String getDisplayType() { return "Sizy mark verified admin"; }
    @Override public String getHelpText() { return "Place after mandatory password and OTP in the admin subflow."; }

    @Override
    public Authenticator create(KeycloakSession session) {
        return new CookieAuthenticator() {
            @Override public boolean requiresUser() { return true; }

            @Override
            public void authenticate(AuthenticationFlowContext context) {
                var login = context.getAuthenticationSession();
                if (AdminCookie.CLIENT.equals(login.getClient().getClientId())) {
                    login.setUserSessionNote(AdminCookie.VERIFIED, context.getUser().getId());
                }
                context.success();
            }
        };
    }
}
