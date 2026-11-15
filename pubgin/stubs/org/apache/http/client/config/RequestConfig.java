package org.apache.http.client.config;

public class RequestConfig {
    public static final RequestConfig DEFAULT = new RequestConfig();

    public static Builder copy(RequestConfig config) { return new Builder(); }
    public static Builder custom() { return new Builder(); }

    public static class Builder {
        public Builder setConnectionRequestTimeout(int connectionRequestTimeout) { return this; }
        public Builder setConnectTimeout(int connectTimeout) { return this; }
        public Builder setSocketTimeout(int socketTimeout) { return this; }
        public Builder setCookieSpec(String cookieSpec) { return this; }
        public RequestConfig build() { return new RequestConfig(); }
    }
}
