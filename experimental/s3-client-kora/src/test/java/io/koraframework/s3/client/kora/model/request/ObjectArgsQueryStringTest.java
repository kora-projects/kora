package io.koraframework.s3.client.kora.model.request;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
            + "&response-content-encoding=gzip&response-content-language=en&response-content-type=text%2Fplain&response-expires=0&versionId=v1");
    }

    @Test
    void headObjectQueryStringMatchesSignedQuery() {
        assertThat(new HeadObjectArgs().setPartNumber(1).setVersionId("v1").toQueryString()).hasToString("partNumber=1&versionId=v1");
        assertThat(new HeadObjectArgs().toQueryString()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '`', value = {
        "3/L4kq+rmSp,                    3%2FL4kq%2BrmSp",
        "a b,                            a%20b",
        "attachment; filename=\"a.pdf\", attachment%3B%20filename%3D%22a.pdf%22",
    })
    void valuesArePercentEncodedOnce(String value, String encoded) {
        var expected = "response-content-disposition=" + encoded + "&versionId=" + encoded;

        assertThat(new GetObjectArgs().setVersionId(value).setResponseContentDisposition(value).toQueryString()).hasToString(expected);
        assertThat(new HeadObjectArgs().setVersionId(value).setResponseContentDisposition(value).toQueryString()).hasToString(expected);
    }

    @Test
    void listMultipartUploadsQueryStringIsEncoded() {
        var args = new ListMultipartUploadsArgs()
            .setDelimiter("/")
            .setKeyMarker("dir/a b+c")
            .setMaxUploads(10)
            .setPrefix("dir/")
            .setUploadIdMarker("id+1");

        assertThat(args.toQueryString()).hasToString("delimiter=%2F&key-marker=dir%2Fa%20b%2Bc&max-uploads=10&prefix=dir%2F&upload-id-marker=id%2B1");
    }
}
