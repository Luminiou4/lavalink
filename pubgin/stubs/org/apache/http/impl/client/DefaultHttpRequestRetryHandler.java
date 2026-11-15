package org.apache.http.impl.client;

import org.apache.http.client.HttpRequestRetryHandler;
import org.apache.http.protocol.HttpContext;
import java.io.IOException;

public class DefaultHttpRequestRetryHandler implements HttpRequestRetryHandler {
    public static final DefaultHttpRequestRetryHandler INSTANCE = new DefaultHttpRequestRetryHandler();

    public DefaultHttpRequestRetryHandler() {}
    public DefaultHttpRequestRetryHandler(int retryCount, boolean requestSentRetryEnabled) {}

    @Override
    public boolean retryRequest(IOException exception, int executionCount, HttpContext context) {
        return false;
    }
}
