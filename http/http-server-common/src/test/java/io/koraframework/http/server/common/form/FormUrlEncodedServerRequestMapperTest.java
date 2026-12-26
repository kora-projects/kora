package io.koraframework.http.server.common.form;

import io.koraframework.http.server.common.request.mapper.FormUrlEncodedServerRequestMapper;
import io.koraframework.http.server.common.response.HttpServerResponseException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FormUrlEncodedServerRequestMapperTest {
    @Test
    void test() {
        var string = "val1=2112&val1=3232&val2=test";

        var map = FormUrlEncodedServerRequestMapper.read(string);

        assertThat(map)
            .hasSize(2)
            .hasEntrySatisfying("val1", v -> assertThat(v.values()).containsExactly("2112", "3232"))
            .hasEntrySatisfying("val2", v -> assertThat(v.values()).containsExactly("test"));
    }

    @Test
    void testNoValue() {
        var string = "val1=2112&val1=3232&val2";

        var map = FormUrlEncodedServerRequestMapper.read(string);

        assertThat(map)
            .hasSize(2)
            .hasEntrySatisfying("val1", v -> assertThat(v.values()).containsExactly("2112", "3232"))
            .hasEntrySatisfying("val2", v -> assertThat(v.values()).isEmpty());
    }

    @Test
    void testDelimitedSplitsBeforeDecoding() {
        var string = "csv=a%2Cb,c&pipes=x|y%7Cz&spaces=one+two%20three&other=1";

        // an encoded delimiter belongs to a value
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited(string, "csv", ",")).containsExactly("a,b", "c");
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited(string, "pipes", "|")).containsExactly("x", "y|z");
        // `+` is a space of a value, the space delimiter is `%20`
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited(string, "spaces", " ")).containsExactly("one two", "three");
    }

    @Test
    void testDelimitedWithEncodedDelimiterOnly() {
        // a client that encodes the delimiter along with the values
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited("csv=1%2C2%2C3", "csv", ",")).containsExactly("1", "2", "3");
    }

    @Test
    void testDelimitedAbsentAndEmpty() {
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited("other=1", "csv", ",")).isNull();
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited("csv=&other=1", "csv", ",")).isEmpty();
        assertThat(FormUrlEncodedServerRequestMapper.readDelimited("csv", "csv", ",")).isEmpty();
    }

    @Test
    void testValueWithEqualsSign() {
        var string = "val1=abc==&val2=x=1";

        var map = FormUrlEncodedServerRequestMapper.read(string);

        assertThat(map)
            .hasSize(2)
            .hasEntrySatisfying("val1", v -> assertThat(v.values()).containsExactly("abc=="))
            .hasEntrySatisfying("val2", v -> assertThat(v.values()).containsExactly("x=1"));
    }

    @Test
    void testEmptyValue() {
        var string = "val1=&val2=test";

        var map = FormUrlEncodedServerRequestMapper.read(string);

        assertThat(map)
            .hasSize(2)
            .hasEntrySatisfying("val1", v -> assertThat(v.values()).containsExactly(""))
            .hasEntrySatisfying("val2", v -> assertThat(v.values()).containsExactly("test"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void testContentTypeWithCharset() throws Exception {
        var body = new ByteArrayInputStream("val1=test".getBytes(StandardCharsets.UTF_8));
        var request = new MultipartReaderUtilsTest.SimpleHttpServerRequest("POST", "/", body, new Map.Entry[]{
            Map.entry("content-type", "application/x-www-form-urlencoded; charset=UTF-8")
        }, Map.of());

        var form = new FormUrlEncodedServerRequestMapper().apply(request);

        assertThat(form.get("val1").values()).containsExactly("test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a=%zz&b=1", "a=%2", "%zz=1"})
    void malformedPercentEscapeIsBadRequest(String body) {
        assertThatThrownBy(() -> FormUrlEncodedServerRequestMapper.read(body))
            .isInstanceOfSatisfying(HttpServerResponseException.class, e -> assertThat(e.code()).isEqualTo(400))
            .hasCauseInstanceOf(IllegalArgumentException.class);
    }
}
