package io.koraframework.database.common.annotation.processor.jdbc;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.ParameterizedTypeName;
import io.koraframework.database.annotation.processor.jdbc.JdbcEntityAnnotationProcessor;
import io.koraframework.database.jdbc.mapper.result.JdbcResultSetMapper;
import io.koraframework.database.jdbc.mapper.result.JdbcRowMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class JdbcEntityTest extends AbstractJdbcEntityTest {

    @Test
    public void testAnnotatedRecordRowMapper() {
        var expectedType = ParameterizedTypeName.get(ClassName.get(JdbcRowMapper.class), className("TestRecord"));

        var graph = compile(expectedType, List.of(), List.of(new JdbcEntityAnnotationProcessor()),
            "@io.koraframework.database.jdbc.annotation.EntityJdbc public record TestRecord(Integer f1, Integer f2){}"
        );
        assertThat(draw.getNodes()).hasSize(2);

        assertThat(graph.get(draw.getNodes().get(0))).isInstanceOf(JdbcRowMapper.class);
    }

    @Test
    public void testAnnotatedRecordResultSetMapper() {
        var expectedType = ParameterizedTypeName.get(ClassName.get(JdbcResultSetMapper.class), className("TestRecord"));

        var graph = compile(expectedType, List.of(), List.of(new JdbcEntityAnnotationProcessor()),
            "@io.koraframework.database.jdbc.annotation.EntityJdbc public record TestRecord(Integer f1, Integer f2){}"
        );
        assertThat(draw.getNodes()).hasSize(2);

        assertThat(graph.get(draw.getNodes().get(0))).isInstanceOf(JdbcResultSetMapper.class);
    }

    @Test
    public void testAnnotatedRecordListResultSetMapper() {
        var expectedType = ParameterizedTypeName.get(ClassName.get(JdbcResultSetMapper.class), ParameterizedTypeName.get(ClassName.get(List.class), className("TestRecord")));

        var graph = compile(expectedType, List.of(), List.of(new JdbcEntityAnnotationProcessor()),
            "@io.koraframework.database.jdbc.annotation.EntityJdbc public record TestRecord(Integer f1, Integer f2){}"
        );
        assertThat(draw.getNodes()).hasSize(2);

        assertThat(graph.get(draw.getNodes().get(0))).isInstanceOf(JdbcResultSetMapper.class);
    }

    @Test
    public void testDeprecatedEntityMappersHaveNoLintWarnings() {
        compileWithLint(List.of(new JdbcEntityAnnotationProcessor()), """
            /** @deprecated v1 */
            @Deprecated
            @io.koraframework.database.jdbc.annotation.EntityJdbc
            public record TestRecord(Integer f1, Integer f2){}
            """);
        compileResult.assertSuccess();
        assertThat(compileResult.lintWarnings()).isEmpty();
    }

    @Test
    public void testEntityWithoutDeprecatedDoesNotSuppressDeprecation() {
        compileWithLint(List.of(new JdbcEntityAnnotationProcessor()), """
            @io.koraframework.database.jdbc.annotation.EntityJdbc
            public record TestRecord(Integer f1, Integer f2){}
            """);
        compileResult.assertSuccess();
        assertThat(compileResult.generatedSource("$TestRecord_JdbcRowMapper")).doesNotContain("@SuppressWarnings");
        assertThat(compileResult.generatedSource("$TestRecord_JdbcResultSetMapper")).doesNotContain("@SuppressWarnings");
        assertThat(compileResult.generatedSource("$TestRecord_ListJdbcResultSetMapper")).doesNotContain("@SuppressWarnings");
    }
}
