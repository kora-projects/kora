package io.koraframework.database.processor.common;

import java.util.List;

public sealed interface MethodParameter {

    record Connection() implements MethodParameter {}

    record Simple(String name) implements MethodParameter {}

    record Entity(String name, List<String> fields) implements MethodParameter {}
}
