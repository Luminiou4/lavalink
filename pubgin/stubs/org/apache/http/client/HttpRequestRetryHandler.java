package org.apache.http.client;

import org.apache.http.protocol.HttpContext;
import java.io.IOException;

public interface HttpRequestRetryHandler {
    boolean retryRequest(IOException exception, int executionCount, HttpContext context);
}
