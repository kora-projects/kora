package io.koraframework.http.server.netty.request;

import io.netty.handler.codec.http.*;
import org.jspecify.annotations.*;

public interface KoraHttpRequest extends HttpRequest {

    String koraMethod();

    long knownContentLength();

    default byte @Nullable [] inlineBodyBytes() {
        return null;
    }
}
