package com.sizylift.keycloak;

import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.browser.CookieAuthenticator;
import org.keycloak.authentication.authenticators.browser.CookieAuthenticatorFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.services.managers.AuthenticationManager;

/** Обычный вход на сайт не даёт права пропустить административную проверку. */
public final class AdminCookie extends CookieAuthenticatorFactory {
    static final String CLIENT = "sizy-admin";
    static final String VERIFIED = "sizy-admin-verified-user";

    @Override public String getId() { return "sizy-admin-cookie"; }
    @Override public String getDisplayType() { return "Sizy verified admin cookie"; }
    @Override public String getHelpText() { return "Resume only an admin session verified with OTP."; }

    @Override
    public Authenticator create(KeycloakSession session) {
        return new CookieAuthenticator() {
            @Override
            public void authenticate(AuthenticationFlowContext context) {
                var client = context.getAuthenticationSession().getClient();
                var identity = AuthenticationManager.authenticateIdentityCookie(context.getSession(), context.getRealm(), true);
                if (!CLIENT.equals(client.getClientId()) || identity == null
                        || !identity.user().getId().equals(identity.session().getNote(VERIFIED))
                        || identity.session().getAuthenticatedClientSessionByClient(client.getId()) == null) {
                    context.attempted();
                    return;
                }
                // Штатная проверка Keycloak сохраняет prompt=login и max_age.
                super.authenticate(context);
            }
        };
    }
}
