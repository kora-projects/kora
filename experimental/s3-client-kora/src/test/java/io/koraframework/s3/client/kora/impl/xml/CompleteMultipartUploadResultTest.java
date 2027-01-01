package io.koraframework.s3.client.kora.impl.xml;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class CompleteMultipartUploadResultTest {

    @Test
    void testAllFields() throws Exception {
        var result = parse("""
            <?xml version="1.0" encoding="UTF-8"?>
            <CompleteMultipartUploadResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
              <Location>http://localhost/bucket/dir/key</Location>
              <Bucket>bucket</Bucket>
              <Key>dir/a &amp; b</Key>
              <ETag>&quot;3858f62230ac3c915f300c664312c11f-9&quot;</ETag>
              <ChecksumType>COMPOSITE</ChecksumType>
            </CompleteMultipartUploadResult>
            """);

        assertThat(result).isEqualTo(new CompleteMultipartUploadResult(
            "http://localhost/bucket/dir/key", "bucket", "dir/a & b", "\"3858f62230ac3c915f300c664312c11f-9\""
        ));
    }

    @Test
    void testUnknownElementsAreIgnored() throws Exception {
        var result = parse("""
            <CompleteMultipartUploadResult>
              <Unknown>junk<Nested>junk</Nested></Unknown>
              <ETag>etag</ETag>
            </CompleteMultipartUploadResult>
            """);

        assertThat(result).isEqualTo(new CompleteMultipartUploadResult(null, null, null, "etag"));
    }

    static CompleteMultipartUploadResult parse(String xml) throws Exception {
        return CompleteMultipartUploadResult.fromXml(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }
}
