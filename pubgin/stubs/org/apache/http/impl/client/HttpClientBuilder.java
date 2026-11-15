package org.apache.http.impl.client;

import org.apache.http.HttpRequestInterceptor;
import org.apache.http.client.HttpRequestRetryHandler;
import org.apache.http.config.SocketConfig;

public class HttpClientBuilder {
    public static HttpClientBuilder create() { return new HttpClientBuilder(); }

    public final HttpClientBuilder setMaxConnTotal(int maxConnTotal) { return this; }
    public final HttpClientBuilder setMaxConnPerRoute(int maxConnPerRoute) { return this; }
    public final HttpClientBuilder setDefaultSocketConfig(SocketConfig config) { return this; }
    public final HttpClientBuilder setUserAgent(String userAgent) { return this; }
    public final HttpClientBuilder addInterceptorFirst(HttpRequestInterceptor itcp) { return this; }
    public final HttpClientBuilder setRetryHandler(HttpRequestRetryHandler retryHandler) { return this; }
}
