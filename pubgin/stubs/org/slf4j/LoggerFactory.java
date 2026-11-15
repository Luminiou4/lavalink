package org.slf4j;

public class LoggerFactory {
    public static Logger getLogger(Class<?> clazz) {
        return new Logger() {
            public void info(String m) {}
            public void info(String f, Object a) {}
            public void info(String f, Object... a) {}
            public void debug(String m) {}
            public void debug(String f, Object a) {}
            public void debug(String f, Object... a) {}
            public void warn(String m) {}
            public void warn(String f, Object a) {}
            public void warn(String f, Object... a) {}
            public void error(String m) {}
            public void error(String f, Object a) {}
            public void error(String f, Object... a) {}
        };
    }
}
