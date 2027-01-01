package io.koraframework.http.server.common.router;

import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

final class PathTemplateMatcherTestSupport {

    private PathTemplateMatcherTestSupport() {}

    interface TestMatcher {

        @Nullable
        Match match(String path);
    }

    record Previous(String template, String value) {}

    record Match(String template, Map<String, String> parameters, String value) {}

    static final class TestBuilder {
        private final HybridPathTemplateMatcher.Builder<String> delegate = HybridPathTemplateMatcher.builder();

        @Nullable
        Previous add(String template, String value) {
            var previous = this.delegate.add(template, value);
            return previous == null
                ? null
                : new Previous(previous.getKey().templateString(), previous.getValue());
        }

        void addAll(TestBuilder source) {
            this.delegate.addAll(source.delegate);
        }

        void remove(String template) {
            this.delegate.remove(template);
        }

        @Nullable
        String get(String template) {
            return this.delegate.get(template);
        }

        Set<String> templates() {
            return this.delegate.getPathTemplates().stream()
                .map(HybridPathTemplate::templateString)
                .collect(Collectors.toSet());
        }

        TestMatcher build() {
            var matcher = this.delegate.build();
            return path -> {
                var match = matcher.match(path);
                return match == null
                    ? null
                    : new Match(match.matchedTemplate(), match.parameters(), match.value());
            };
        }
    }
}
