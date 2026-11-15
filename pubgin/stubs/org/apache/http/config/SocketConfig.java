package org.apache.http.config;

public class SocketConfig {
    public static Builder custom() { return new Builder(); }

    public static class Builder {
        public Builder setSoTimeout(int soTimeout) { return this; }
        public Builder setSoReuseAddress(boolean soReuseAddress) { return this; }
        public Builder setSoKeepAlive(boolean soKeepAlive) { return this; }
        public Builder setTcpNoDelay(boolean tcpNoDelay) { return this; }
        public Builder setSndBufSize(int sndBufSize) { return this; }
        public Builder setRcvBufSize(int rcvBufSize) { return this; }
        public SocketConfig build() { return new SocketConfig(); }
    }
}
