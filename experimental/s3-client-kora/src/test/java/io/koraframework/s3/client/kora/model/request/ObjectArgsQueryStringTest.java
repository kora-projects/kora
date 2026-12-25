package io.koraframework.s3.client.kora.model.request;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObjectArgsQueryStringTest {

    @Test
    void getObjectQueryStringMatchesSignedQuery() {
        var args = new GetObjectArgs()
            .setPartNumber(1)
            .setResponseCacheControl("no-cache")
            .setResponseContentDisposition("inline")
            .setResponseContentEncoding("gzip")
            .setResponseContentLanguage("en")
            .setResponseContentType("text/plain")
            .setResponseExpires("0")
            .setVersionId("v1");

        assertThat(args.toQueryString()).hasToString("partNumber=1&response-cache-control=no-cache&response-content-disposition=inline"
            + "&response-content-encoding=gzip&response-content-language=en&response-content-type=text/plain&response-expires=0&versionId=v1");
    }

    @Test
    void headObjectQueryStringMatchesSignedQuery() {
        assertThat(new HeadObjectArgs().setPartNumber(1).setVersionId("v1").toQueryString()).hasToString("partNumber=1&versionId=v1");
        assertThat(new HeadObjectArgs().toQueryString()).isEmpty();
    }
}
