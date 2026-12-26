package io.koraframework.openapi.generator;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

final class LanguageWords {

    static final Set<String> JAVA_PRIMITIVES = Set.of(
        "String",
        "boolean",
        "Boolean",
        "double",
        "Double",
        "int",
        "Integer",
        "long",
        "Long",
        "float",
        "Float",
        "Object",
        "byte[]"
    );
    static final Set<String> KOTLIN_PRIMITIVES = Set.of(
        "ByteArray",
        "String",
        "boolean",
        "Boolean",
        "Double",
        "Int",
        "Long",
        "Float",
        "Object"
    );

    private static final List<String> SPECIAL_WORDS = List.of(
        // special words
        "object",
        // used as internal variables, can collide with parameter names
        "error",
        "localVarPath", "localVarQueryParams", "localVarCollectionQueryParams",
        "localVarHeaderParams", "localVarCookieParams", "localVarFormParams", "localVarPostBody",
        "localVarAccepts", "localVarAccept", "localVarContentTypes",
        "localVarContentType", "localVarAuthNames", "localReturnType"
        //  "ApiClient", "ApiException", "ApiResponse", "Configuration", "StringUtil",
    );
    private static final List<String> JAVA_RESERVED_WORDS = List.of(
        // Java Reserved Words
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
        "class", "const", "continue", "default", "do", "double", "else", "enum",
        "extends", "final", "finally", "float", "for", "goto", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new", "package",
        "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient",
        "try", "void", "volatile", "while", "var", "record", "yield", "sealed", "null", "when", "true", "false"
    );
    private static final List<String> KOTLIN_RESERVED_WORDS = List.of(
        // Kotlin Reserved Words

        // Kotlin Reserved Keywords but available for field name/class name/func name cause naming is more general
        // "native", "actual", "annotation", "companion", "const", "expect", "operator", "out", "reified", "protected", "final", "tailrec",

        // Kotlin Reserved Words available but restricted cause naming is too close to Kotlin general usage words
        "enum", "suspend", "abstract", "lateinit", "override", "private", "public", "sealed",

        "as", "break", "by", "catch", "class",
        "constructor", "continue", "data", "do", "dynamic",
        "else", "enum", "external", "false", "finally", "for",
        "fun", "if", "import", "in", "inline", "interface", "internal", "is",
        "null", "object", "package",
        "public", "return", "set", "super",
        "this", "throw", "true", "try", "typealias", "typeof",
        "val", "var", "when", "where", "while"
    );

    private LanguageWords() {}

    static List<String> reservedWords(boolean isJava) {
        return Stream.concat(SPECIAL_WORDS.stream(), (isJava ? JAVA_RESERVED_WORDS : KOTLIN_RESERVED_WORDS).stream()).distinct().toList();
    }
}
