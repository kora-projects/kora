package io.koraframework.config.hocon;

import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigParseOptions;
import io.koraframework.config.common.ConfigValue;
import io.koraframework.config.common.mapper.ConfigValueMapperModule;
import io.koraframework.config.common.origin.ConfigOrigin;
import io.koraframework.config.common.origin.ContainerConfigOrigin;
import io.koraframework.config.common.origin.FileConfigOrigin;
import io.koraframework.config.common.origin.SimpleConfigOrigin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HoconConfigFactoryTest {

    @Test
    void testFromHocon() {
        var hocon = ConfigFactory.parseString("""
                testObject {
                  f1 = "test1"
                }
                test {
                  f1 = "test1"
                  f2 = prefix_${testObject.f1}_suffix
                  f3 = 10
                  f4 = 15 seconds
                  f5 = true
                }
                testArray = [1, 2, 3]
                """)
            .resolve();

        var config = HoconConfigFactory.fromHocon(new SimpleConfigOrigin(""), hocon);

        assertThat(config.get("testObject")).isInstanceOf(ConfigValue.ObjectValue.class);
        assertThat(config.get("testObject.f1")).isInstanceOf(ConfigValue.StringValue.class)
            .extracting(ConfigValue::asString).isEqualTo("test1");

        assertThat(config.get("test")).isInstanceOf(ConfigValue.ObjectValue.class);
        assertThat(config.get("test.f1")).isInstanceOf(ConfigValue.StringValue.class)
            .extracting(ConfigValue::asString).isEqualTo("test1");
        assertThat(config.get("test.f2")).isInstanceOf(ConfigValue.StringValue.class)
            .extracting(ConfigValue::asString).isEqualTo("prefix_test1_suffix");
        assertThat(config.get("test.f3")).isInstanceOf(ConfigValue.NumberValue.class)
            .extracting(ConfigValue::asNumber).isEqualTo(10);
        assertThat(config.get("test.f4")).isInstanceOf(ConfigValue.StringValue.class)
            .extracting(ConfigValue::asString).isEqualTo("15 seconds");
        assertThat(config.get("test.f5")).isInstanceOf(ConfigValue.BooleanValue.class)
            .extracting(ConfigValue::asBoolean).isEqualTo(true);
        assertThat(config.get("testArray")).isInstanceOf(ConfigValue.ArrayValue.class)
            .extracting(v -> v.asArray().value().stream().map(ConfigValue::value).toList())
            .isEqualTo(List.of(1, 2, 3));
    }

    @Test
    void testTrackingIncluderRecordsIncludedFile() throws IOException {
        var tempDir = Files.createTempDirectory("hocon-test");
        try {
            var overrideFile = tempDir.resolve("override.conf");
            Files.writeString(overrideFile, """
                database.url = "jdbc:postgresql://prod:5432/db"
                """);

            var mainFile = tempDir.resolve("application.conf");
            Files.writeString(mainFile, """
                include file("%s")
                database.username = "user"
                """.formatted(hoconPath(overrideFile)));

            var includer = new TrackingConfigIncluder();
            var options = ConfigParseOptions.defaults().setIncluder(includer);
            ConfigFactory.parseFile(mainFile.toFile(), options);

            assertThat(includer.getIncludedFiles()).hasSize(1);
            assertThat(includer.getIncludedFiles()).contains(overrideFile.toAbsolutePath());
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> p.toFile().delete());
        }
    }

    @Test
    void testTrackingIncluderRecordsNestedIncludes() throws IOException {
        var tempDir = Files.createTempDirectory("hocon-test");
        try {
            var level2File = tempDir.resolve("level2.conf");
            Files.writeString(level2File, """
                database.pool = 10
                """);

            var level1File = tempDir.resolve("level1.conf");
            Files.writeString(level1File, """
                include file("%s")
                database.url = "jdbc:postgresql://prod:5432/db"
                """.formatted(hoconPath(level2File)));

            var mainFile = tempDir.resolve("application.conf");
            Files.writeString(mainFile, """
                include file("%s")
                database.username = "user"
                """.formatted(hoconPath(level1File)));

            var includer = new TrackingConfigIncluder();
            var options = ConfigParseOptions.defaults().setIncluder(includer);
            ConfigFactory.parseFile(mainFile.toFile(), options);

            assertThat(includer.getIncludedFiles()).hasSize(2);
            assertThat(includer.getIncludedFiles()).contains(level1File.toAbsolutePath());
            assertThat(includer.getIncludedFiles()).contains(level2File.toAbsolutePath());
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> p.toFile().delete());
        }
    }

    @Test
    void testTrackingIncluderRecordsHeuristicInclude() throws IOException {
        var tempDir = Files.createTempDirectory("hocon-test");
        try {
            var overrideFile = tempDir.resolve("override.conf");
            Files.writeString(overrideFile, """
                database.url = "jdbc:postgresql://prod:5432/db"
                """);

            var mainFile = tempDir.resolve("application.conf");
            Files.writeString(mainFile, """
                include "override.conf"
                database.username = "user"
                """);

            var includer = new TrackingConfigIncluder();
            var options = ConfigParseOptions.defaults().setIncluder(includer);
            ConfigFactory.parseFile(mainFile.toFile(), options);

            assertThat(includer.getIncludedFiles()).hasSize(1);
            assertThat(includer.getIncludedFiles()).contains(overrideFile.toAbsolutePath());
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> p.toFile().delete());
        }
    }

    @Test
    void fileOriginTracksOptionalIncludesThatDoNotExistYet(@TempDir Path dir) throws IOException {
        var mainFile = dir.resolve("application.conf");
        Files.writeString(mainFile, """
            include file("%s")
            include "relative.conf"
            database.username = "user"
            """.formatted(hoconPath(dir.resolve("absolute.conf"))));

        assertThat(trackedFiles(HoconConfigFactory.fileOrigin(mainFile))).containsExactly(
            mainFile, dir.resolve("absolute.conf"), dir.resolve("relative.conf")
        );
    }

    @Test
    void fileOriginTracksEveryFileAnIncludeWithoutExtensionCanLoad(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("absolute.conf"), "a = 1\n");
        Files.writeString(dir.resolve("relative.json"), "{\"b\": 2}\n");
        var mainFile = dir.resolve("application.conf");
        Files.writeString(mainFile, """
            include file("%s")
            include "relative"
            """.formatted(hoconPath(dir.resolve("absolute"))));

        assertThat(trackedFiles(HoconConfigFactory.fileOrigin(mainFile))).containsExactly(
            mainFile,
            dir.resolve("absolute.conf"), dir.resolve("absolute.json"), dir.resolve("absolute.properties"),
            dir.resolve("relative.conf"), dir.resolve("relative.json"), dir.resolve("relative.properties")
        );
    }

    @Test
    void fileOriginDoesNotTrackUrlIncludes(@TempDir Path dir) throws IOException {
        var mainFile = dir.resolve("application.conf");
        var url = dir.resolve("missing.conf").toUri();
        Files.writeString(mainFile, """
            include url("%s")
            include "%s"
            include classpath("missing.conf")
            """.formatted(url, url));

        assertThat(trackedFiles(HoconConfigFactory.fileOrigin(mainFile))).containsExactly(mainFile);
    }

    private static List<Path> trackedFiles(ConfigOrigin origin) {
        if (origin instanceof FileConfigOrigin file) {
            return List.of(file.path());
        }
        return ((ContainerConfigOrigin) origin).origins().stream()
            .map(o -> ((FileConfigOrigin) o).path())
            .toList();
    }

    @Test
    void resourceOriginTracksFileIncludes() throws Exception {
        var tempDir = Files.createTempDirectory("hocon-test");
        try {
            var overrideFile = tempDir.resolve("override.conf").toAbsolutePath();
            Files.writeString(overrideFile, """
                database.pool = 20
                """);

            var mainFile = tempDir.resolve("application.conf");
            Files.writeString(mainFile, """
                include file("%s")
                database.username = "user"
                """.formatted(hoconPath(overrideFile)));

            // application config loaded as a resource (e.g. packaged inside a jar),
            // pulling in an external file via include file("...") (e.g. a k8s ConfigMap override)
            var origin = HoconConfigFactory.resourceOrigin(mainFile.toUri().toURL());

            assertThat(origin).isInstanceOf(ContainerConfigOrigin.class);
            var includedFilePaths = ((ContainerConfigOrigin) origin).origins().stream()
                .filter(o -> o instanceof FileConfigOrigin)
                .map(o -> ((FileConfigOrigin) o).path())
                .toList();

            assertThat(includedFilePaths).contains(overrideFile);
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach(p -> p.toFile().delete());
        }
    }

    private String hoconPath(Path path) {
        return path.toAbsolutePath().toString().replace(File.separator, "/");
    }

    @Test
    void testListWithNull() {
        var hocon = ConfigFactory.parseString("hosts = [a, null, b]").resolve();

        var config = HoconConfigFactory.fromHocon(new SimpleConfigOrigin(""), hocon).resolve();

        var hosts = config.get("hosts").asArray().value();
        assertThat(hosts).hasSize(3);
        assertThat(hosts.get(1)).isInstanceOf(ConfigValue.NullValue.class);
        assertThat(hosts.get(1).origin().path()).hasToString("ROOT.hosts.1");
    }

    @Test
    void testFractionalNumberKeepsAllDigits() {
        var config = HoconConfigFactory.fromHocon(new SimpleConfigOrigin(""), ConfigFactory.parseString("""
            amount = 12345678901234567.89
            negative = -0.1
            """).resolve());
        var mapper = new ConfigValueMapperModule() {}.bigDecimalConfigValueMapper();

        assertThat(mapper.map(config.get("amount"))).isEqualTo(new BigDecimal("12345678901234567.89"));
        assertThat(mapper.map(config.get("negative"))).isEqualTo(new BigDecimal("-0.1"));
    }

    @Test
    void testBigIntegerRejectsFraction() {
        var config = HoconConfigFactory.fromHocon(new SimpleConfigOrigin(""), ConfigFactory.parseString("""
            fraction = 1.5
            integral = 2.0
            """).resolve());
        var mapper = new ConfigValueMapperModule() {}.bigIntegerConfigValueMapper();

        assertThatThrownBy(() -> mapper.map(config.get("fraction")));
        assertThat(mapper.map(config.get("integral"))).isEqualTo(BigInteger.TWO);
    }
}
