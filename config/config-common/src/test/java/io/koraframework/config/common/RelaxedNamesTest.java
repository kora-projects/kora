package io.koraframework.config.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.util.DefaultLocale;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static io.koraframework.config.common.util.ConfigMappingUtils.fromMap;

public class RelaxedNamesTest {
    @Test
    void testRelaxedNames() {
        assertThat(fromMap(Map.of("someTestFieldWithCAPSAnd42Numbers", "test-value")).get("someTestFieldWithCAPSAnd42Numbers").asString()).isEqualTo("test-value");
        assertThat(fromMap(Map.of("some-test-field-with-caps-and-42-numbers", "test-value")).get("someTestFieldWithCAPSAnd42Numbers").asString()).isEqualTo("test-value");
        assertThat(fromMap(Map.of("some_test_field_with_caps_and_42_numbers", "test-value")).get("someTestFieldWithCAPSAnd42Numbers").asString()).isEqualTo("test-value");
    }

    @Test
    @DefaultLocale("tr")
    void testRelaxedNamesDoNotDependOnDefaultLocale() {
        assertThat(fromMap(Map.of("max-idle-time", "test-value")).get("maxIdleTime").asString()).isEqualTo("test-value");
        assertThat(fromMap(Map.of("max_idle_time", "test-value")).get("maxIdleTime").asString()).isEqualTo("test-value");
    }
}
