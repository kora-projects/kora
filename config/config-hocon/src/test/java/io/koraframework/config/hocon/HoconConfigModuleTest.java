package io.koraframework.config.hocon;

import com.typesafe.config.ConfigException;
import io.koraframework.config.common.Config;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HoconConfigModuleTest {

    @Test
    void relativeIncludeInConfigFileIsResolvedNextToIt(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("secrets.conf"), "db.password = s3cret\n");
        var main = dir.resolve("application.conf");
        Files.writeString(main, """
            db.user = app
            include "secrets.conf"
            """);

        var config = withProperty("config.file", main.toString(), HoconConfigModuleTest::loadApplicationConfig);

        assertThat(config.get("db.user").asString()).isEqualTo("app");
        assertThat(config.get("db.password").asString()).isEqualTo("s3cret");
    }

    @Test
    void relativeIncludeInConfigResourceFromDirectoryIsResolvedNextToIt(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("app"));
        Files.writeString(dir.resolve("app/secrets.conf"), "db.password = s3cret\n");
        Files.writeString(dir.resolve("app/application.conf"), """
            db.user = app
            include "secrets.conf"
            """);

        var config = withClassLoader(dir, () -> withProperty("config.resource", "app/application.conf", HoconConfigModuleTest::loadApplicationConfig));

        assertThat(config.get("db.user").asString()).isEqualTo("app");
        assertThat(config.get("db.password").asString()).isEqualTo("s3cret");
    }

    @Test
    void includeInConfigResourceFromJarIsResolvedOnClasspath(@TempDir Path dir) throws Exception {
        var jar = dir.resolve("config.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            putEntry(out, "application.conf", """
                db.user = app
                include "secrets.conf"
                """);
            putEntry(out, "secrets.conf", "db.password = s3cret\n");
        }

        var config = withClassLoader(jar, () -> withProperty("config.resource", "application.conf", HoconConfigModuleTest::loadApplicationConfig));

        assertThat(config.get("db.user").asString()).isEqualTo("app");
        assertThat(config.get("db.password").asString()).isEqualTo("s3cret");
    }

    @Test
    void relativeIncludeInConfigResourceFromJarFolderIsResolvedNextToIt(@TempDir Path dir) throws Exception {
        var config = loadFromJar(dir, "prod/application.conf", Map.of(
            "prod/application.conf", "include \"conf/secrets\"\ninclude \"db.conf\"\n",
            "prod/conf/secrets.conf", "include \"password\"\ninclude \"common\"\n",
            "prod/conf/password.json", "{\"password\": \"s3cret\"}",
            "prod/db.conf", "db = prod\n",
            "db.conf", "db = root\n",
            "common.conf", "common = root\n"
        ));

        assertThat(config.get("password").asString()).isEqualTo("s3cret");
        assertThat(config.get("db").asString()).isEqualTo("prod");
        assertThat(config.get("common").asString()).isEqualTo("root");
    }

    @Test
    void includeInConfigResourceFromJarFolderFallsBackToClasspathRoot(@TempDir Path dir) throws Exception {
        var config = loadFromJar(dir, "prod/application.conf", Map.of(
            "prod/application.conf", "include \"application\"\ninclude \"db\"\nname = prod\n",
            "prod/db.conf", "include \"application\"\ninclude \"db\"\n",
            "application.conf", "name = root\napplication = root\n",
            "db.conf", "db = root\n"
        ));

        assertThat(config.get("name").asString()).isEqualTo("prod");
        assertThat(config.get("application").asString()).isEqualTo("root");
        assertThat(config.get("db").asString()).isEqualTo("root");
    }

    @Test
    void includesWithExplicitLocationInConfigResourceFromJarFolderDoNotLookInTheFolder(@TempDir Path dir) throws Exception {
        var external = Files.writeString(dir.resolve("external.conf"), "include \"fromFile\"\n");
        var url = Files.writeString(dir.resolve("url.conf"), "include \"fromUrl\"\n").toUri();
        var config = loadFromJar(dir, "prod/application.conf", Map.of(
            "prod/application.conf", """
                include classpath("nested/db")
                include file("%s")
                include url("%s")
                """.formatted(external.toString().replace("\\", "\\\\"), url),
            "nested/db.conf", "include \"password\"\n",
            "nested/password.conf", "password = nested\n",
            "prod/password.conf", "password = prod\n",
            "prod/nested/db.conf", "password = prod\n",
            "prod/fromFile.conf", "byFile = prod\n",
            "fromFile.conf", "byFile = root\n",
            "prod/fromUrl.conf", "byUrl = prod\n",
            "fromUrl.conf", "byUrl = root\n"
        ));

        assertThat(config.get("password").asString()).isEqualTo("nested");
        assertThat(config.get("byFile").asString()).isEqualTo("root");
        assertThat(config.get("byUrl").asString()).isEqualTo("root");
    }

    @Test
    void requiredIncludeInConfigResourceFromJar(@TempDir Path dir) throws Exception {
        var main = "include required(\"secrets\")\n";

        assertThat(loadFromJar(dir, "application.conf", Map.of("application.conf", main, "secrets.conf", "password = root\n")).get("password").asString())
            .isEqualTo("root");
        assertThat(loadFromJar(dir, "prod/application.conf", Map.of("prod/application.conf", main, "prod/secrets.conf", "password = prod\n")).get("password").asString())
            .isEqualTo("prod");
        assertThatThrownBy(() -> loadFromJar(dir, "prod/application.conf", Map.of("prod/application.conf", main)))
            .isInstanceOf(ConfigException.IO.class)
            .hasMessageContaining("secrets");
    }

    @Test
    void optionalIncludeIsSkippedWhenItsOwnRequiredIncludeIsMissing(@TempDir Path dir) throws Exception {
        var main = "include \"secrets\"\nname = app\n";

        assertThat(loadFromJar(dir, "prod/application.conf", Map.of("prod/application.conf", main, "secrets.conf", "include required(\"missing\")\n")).get("name").asString())
            .isEqualTo("app");
        assertThat(loadFromJar(dir, "prod/application.conf", Map.of("prod/application.conf", main, "prod/secrets.conf", "include required(file(\"/missing/secrets.conf\"))\n")).get("name").asString())
            .isEqualTo("app");
    }

    @Test
    void syntaxErrorInConfigResourceFromJarNamesTheResource(@TempDir Path dir) {
        assertThatThrownBy(() -> loadFromJar(dir, "application.conf", Map.of("application.conf", "name = app\nbroken = }\n")))
            .isInstanceOf(ConfigException.Parse.class)
            .hasMessageContaining(".jar!/application.conf: 2:");
    }

    @Test
    void includeInConfigResourceFromMultiReleaseJarIsResolvedByResourceName(@TempDir Path dir) throws Exception {
        var manifest = "Manifest-Version: 1.0\nMulti-Release: true\n";
        var main = "include \"db\"\n";

        assertThat(loadFromJar(dir, "application.conf", Map.of(
            "META-INF/MANIFEST.MF", manifest,
            "application.conf", "",
            "db.conf", "",
            "META-INF/versions/9/application.conf", main,
            "META-INF/versions/9/db.conf", "db = 9\n",
            "META-INF/versions/11/db.conf", "db = 11\n"
        )).get("db").asString()).isEqualTo("11");
        assertThat(loadFromJar(dir, "prod/application.conf", Map.of(
            "META-INF/MANIFEST.MF", manifest,
            "prod/application.conf", "",
            "prod/db.conf", "",
            "META-INF/versions/9/prod/application.conf", main,
            "META-INF/versions/11/prod/db.conf", "db = prod\n"
        )).get("db").asString()).isEqualTo("prod");
    }

    private static Config loadFromJar(Path dir, String resource, Map<String, String> entries) throws Exception {
        var jar = Files.createTempFile(dir, "config", ".jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) {
                putEntry(out, entry.getKey(), entry.getValue());
            }
        }
        return withClassLoader(jar, () -> withProperty("config.resource", resource, HoconConfigModuleTest::loadApplicationConfig));
    }

    private static Config loadApplicationConfig() throws Exception {
        var module = new HoconConfigModule() {};
        var origin = module.applicationConfigOrigin();
        var hocon = module.applicationConfigHocon(module.applicationConfigHoconUnresolved(origin));
        return module.applicationConfig(origin, hocon);
    }

    private static void putEntry(JarOutputStream out, String name, String content) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    private interface ConfigLoader {
        Config load() throws Exception;
    }

    private static Config withClassLoader(Path classpath, ConfigLoader loader) throws Exception {
        var thread = Thread.currentThread();
        var prev = thread.getContextClassLoader();
        try (var classLoader = new URLClassLoader(new URL[]{classpath.toUri().toURL()}, prev)) {
            thread.setContextClassLoader(classLoader);
            return loader.load();
        } finally {
            thread.setContextClassLoader(prev);
        }
    }

    private static Config withProperty(String key, String value, ConfigLoader loader) throws Exception {
        var prev = System.getProperty(key);
        System.setProperty(key, value);
        try {
            return loader.load();
        } finally {
            if (prev == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, prev);
            }
        }
    }
}
