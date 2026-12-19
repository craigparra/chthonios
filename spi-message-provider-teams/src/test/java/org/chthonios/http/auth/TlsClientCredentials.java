package org.chthonios.http.auth;

import javax.net.ssl.SSLContext;

/** Test access to the client-credentials strategy with a trust-everything TLS context for a WireMock token endpoint. */
public final class TlsClientCredentials {
    private TlsClientCredentials() {}

    public static AuthenticationFactory trusting() throws Exception {
        var context = SSLContext.getInstance("TLS");
        context.init(null, new javax.net.ssl.TrustManager[]{new javax.net.ssl.X509TrustManager() {
            @Override public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String type) {}
            @Override public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String type) {}
            @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                return new java.security.cert.X509Certificate[0];
            }
        }}, null);
        return new ClientCredentialsFactory(context, System::nanoTime);
    }
}
