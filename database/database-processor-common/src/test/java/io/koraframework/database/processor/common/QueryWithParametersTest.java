package io.koraframework.database.processor.common;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class QueryWithParametersTest {

    @Test
    void unknownParameterListsAvailableParameters() {
        var error = catchThrowableOfType(QueryParameterException.class, () -> QueryWithParameters.parse(
            "SELECT * FROM test WHERE id = :userId",
            List.of(new MethodParameter.Simple("id"), new MethodParameter.Simple("name"))
        ));

        assertThat(error.parameterIndex()).isNull();
        assertThat(error.getMessage()).isEqualTo("""
            SQL query placeholder has no matching method parameter:
              :userId

            Problem:
              Query contains ':userId', but repository method has no parameter or entity field with this name.

            Available parameters:
              - :id
              - :name

            Hint:
              Parameters are matched by ':name'. Entity fields are matched as ':entity.field'.

            Fix:
              Rename ':userId' to one of the available parameters, add a method parameter named 'userId', or use the correct entity field placeholder.""");
    }

    @Test
    void unknownEntityFieldListsAvailableFields() {
        var error = catchThrowableOfType(QueryParameterException.class, () -> QueryWithParameters.parse(
            "SELECT * FROM test WHERE name = :dto.name",
            List.of(new MethodParameter.Entity("dto", List.of("dto.id", "dto.value")))
        ));

        assertThat(error.parameterIndex()).isNull();
        assertThat(error.getMessage()).isEqualTo("""
            SQL query placeholder has no matching entity field:
              :dto.name

            Problem:
              Query contains ':dto.name', but parameter 'dto' has no mapped field with this name.

            Available fields for parameter 'dto':
              - :dto.id
              - :dto.value

            Hint:
              Entity fields are matched as ':entity.field'. Embedded fields use the same dotted form.

            Fix:
              Rename ':dto.name' to one of the available fields, or add the missing field to the entity.""");
    }

    @Test
    void unusedParameterAfterConnectionKeepsItsPosition() {
        var error = catchThrowableOfType(QueryParameterException.class, () -> QueryWithParameters.parse(
            "SELECT 1",
            List.of(new MethodParameter.Connection(), new MethodParameter.Simple("value"))
        ));

        assertThat(error.parameterIndex()).isEqualTo(1);
    }

    @Test
    void repeatedPlaceholdersAreNumberedInSqlOrder() {
        var query = QueryWithParameters.parse(
            "SELECT :a, :b, :a",
            List.of(new MethodParameter.Simple("a"), new MethodParameter.Simple("b"))
        );

        assertThat(query.rawQuery()).isEqualTo("SELECT :a, :b, :a");
        assertThat(query.sql()).isEqualTo("SELECT ?, ?, ?");
        assertThat(query.parameters()).containsExactly(
            new QueryWithParameters.QueryParameter("a", 0, List.of(0, 2)),
            new QueryWithParameters.QueryParameter("b", 1, List.of(1))
        );
    }

    @Test
    void entityWithoutFieldsHasNoAvailableFields() {
        var error = catchThrowableOfType(QueryParameterException.class, () -> QueryWithParameters.parse(
            "SELECT :dto.id",
            List.of(new MethodParameter.Entity("dto", List.of()))
        ));

        assertThat(error.getMessage())
            .startsWith("SQL query placeholder has no matching entity field:")
            .contains("Available fields for parameter 'dto':\n  - <none>\n");
    }
}
