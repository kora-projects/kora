package io.koraframework.s3.client.kora.impl.xml;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class XmlResponseParsingTest {

    interface Parser {
        Object parse(InputStream is) throws Exception;
    }

    static Stream<Arguments> allResponses() {
        return Stream.concat(responses(), Stream.of(
            response("CompleteMultipartUploadResult", "<CompleteMultipartUploadResult>%s<ETag/></CompleteMultipartUploadResult>",
                is -> CompleteMultipartUploadResult.fromXml(is).etag())
        ));
    }

    static Stream<Arguments> responses() {
        return Stream.of(
            response("S3Error", "<Error><Code>NoSuchKey</Code><Key>%s</Key></Error>",
                is -> S3Error.fromXml(is).key()),
            response("InitiateMultipartUploadResult", "<InitiateMultipartUploadResult><Key>%s</Key></InitiateMultipartUploadResult>",
                is -> InitiateMultipartUploadResult.fromXml(is).key()),
            response("DeleteObjectsResult", "<DeleteResult><Deleted><Key>%s</Key></Deleted></DeleteResult>",
                is -> DeleteObjectsResult.fromXml(is).deleted().getFirst().key()),
            response("ListBucketResult", "<ListBucketResult><Contents><ETag>%s</ETag><Size>1</Size></Contents></ListBucketResult>",
                is -> ListBucketResult.fromXml(is).contents().getFirst().eTag()),
            response("ListMultipartUploadsResult", "<ListMultipartUploadsResult><Upload><Key>%s</Key></Upload></ListMultipartUploadsResult>",
                is -> ListMultipartUploadsResult.fromXml(is).uploads().getFirst().key()),
            response("ListPartsResult", "<ListPartsResult><Key>%s</Key><IsTruncated>false</IsTruncated></ListPartsResult>",
                is -> ListPartsResult.fromXml(is).key())
        );
    }

    @ParameterizedTest
    @MethodSource("responses")
    void testPredefinedEntitiesAreDecoded(String template, Parser parser) throws Exception {
        var xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + template.formatted("&quot;a&quot; &amp; b");

        assertThat(parser.parse(stream(xml))).isEqualTo("\"a\" & b");
    }

    @ParameterizedTest
    @MethodSource("allResponses")
    void testEntityDeclaredByResponseIsNotResolved(String template, Parser parser, @TempDir Path dir) throws Exception {
        var file = Files.writeString(dir.resolve("secret.txt"), "secret-marker");

        var fromFile = outcome(parser, "<!DOCTYPE r [<!ENTITY x SYSTEM \"" + file.toUri() + "\">]>" + template.formatted("&x;"));
        var fromDocument = outcome(parser, "<!DOCTYPE r [<!ENTITY a \"secret\"><!ENTITY x \"&a;-marker\">]>" + template.formatted("&x;"));

        assertThat(fromFile).doesNotContain("secret-marker");
        assertThat(fromDocument).doesNotContain("secret-marker");
    }

    @ParameterizedTest
    @MethodSource("allResponses")
    void testUrlsNamedByResponseAreNotRequested(String template, Parser parser) throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var body = template.formatted("v");

            outcome(parser, "<!DOCTYPE r SYSTEM \"" + url + "/external.dtd\">" + body);
            outcome(parser, "<!DOCTYPE r [<!ENTITY % p SYSTEM \"" + url + "/parameter.dtd\"> %p;]>" + body);
            outcome(parser, "<!DOCTYPE r [<!ENTITY x SYSTEM \"" + url + "/general\">]>" + template.formatted("&x;"));

            assertThat(requests).isEqualTo(List.of());
        } finally {
            server.stop(0);
        }
    }

    private static Arguments response(String name, String template, Parser parser) {
        return Arguments.of(Named.of(name, template), parser);
    }

    private static String outcome(Parser parser, String xml) {
        try {
            return String.valueOf(parser.parse(stream(xml)));
        } catch (Exception e) {
            var trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            return trace.toString();
        }
    }

    private static InputStream stream(String xml) {
        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    }
}
