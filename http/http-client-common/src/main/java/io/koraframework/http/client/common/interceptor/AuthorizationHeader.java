package io.koraframework.http.client.common.interceptor;

import io.koraframework.http.client.common.auth.HttpClientTokenProvider;
import io.koraframework.http.client.common.request.HttpClientRequest;
import io.koraframework.http.client.common.response.HttpClientResponse;

final class AuthorizationHeader {

    private AuthorizationHeader() { }

    static HttpClientResponse processRequest(HttpClientInterceptor.InterceptChain chain,
                                             HttpClientRequest request,
                                             HttpClientTokenProvider tokenProvider,
                                             String scheme) throws Exception {
        var token = tokenProvider.getToken(request);
        if (token == null || token.isBlank()) {
            return chain.process(request);
        }
        return chain.process(request.toBuilder().header("authorization", scheme + " " + token).build());
    }
}
