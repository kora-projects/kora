package io.koraframework.config.yaml;

import io.koraframework.common.annotation.Tag;
import io.koraframework.config.common.ConfigModule;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.ConfigMappingUtils;
import io.koraframework.config.common.ConfigMergingUtils;
import io.koraframework.config.common.annotation.ApplicationConfig;
import io.koraframework.config.common.mapper.ConfigValueMapperModule;
import io.koraframework.config.common.origin.ConfigOrigin;
import io.koraframework.config.common.origin.FileConfigOrigin;
import io.koraframework.config.common.origin.ResourceConfigOrigin;
import io.koraframework.config.common.origin.SimpleConfigOrigin;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;

public interface YamlConfigModule extends ConfigModule, ConfigValueMapperModule {

    @ApplicationConfig
    default ConfigOrigin applicationConfigOrigin() throws URISyntaxException {
        var resource = System.getProperty("config.resource");
        int specified = 0;
        if (resource != null)
            specified += 1;
        var file = System.getProperty("config.file");
        if (file != null)
            specified += 1;

        if (specified == 0) {
            resource = "application.yaml";
        } else if (specified > 1) {
            throw new IllegalArgumentException("Application config source is ambiguous: both 'config.file'='%s' and 'config.resource'='%s' are set; remove one of these system properties".formatted(file, resource));
        }
        if (resource != null) {
            if (resource.startsWith("/")) {
                resource = resource.substring(1);
            }
            var loader = Thread.currentThread().getContextClassLoader();
            var resourceUrl = loader.getResource(resource);
            if (resourceUrl == null) {
                return new SimpleConfigOrigin("empty");
            }
            if (resourceUrl.getProtocol().equals("file")) {
                return new FileConfigOrigin(Path.of(resourceUrl.toURI()));
            }
            return new ResourceConfigOrigin(resourceUrl);
        } else {
            return new FileConfigOrigin(Path.of(file));
        }
    }

    @Tag(YamlConfigModule.class)
    default Config applicationConfigYamlReference() throws Exception {
        var references = Thread.currentThread().getContextClassLoader().getResources("reference.yaml");
        var config = ConfigMappingUtils.fromMap("empty", Map.of());
        while (references.hasMoreElements()) {
            var referenceUrl = references.nextElement();
            var origin = new ResourceConfigOrigin(referenceUrl);
            var connection = referenceUrl.openConnection();
            try (var is = connection.getInputStream()) {
                var yamlConfig = YamlConfigFactory.fromYaml(origin, is);
                try {
                    yamlConfig.resolve();
                } catch (Exception e) {
                    throw new IllegalStateException("Reference config '%s' cannot be resolved without external application config; define defaults inside reference.yaml, make references optional, or provide default values".formatted(origin.description()), e);
                }
                config = ConfigMergingUtils.merge(yamlConfig, config);
            } finally {
                if (connection instanceof AutoCloseable closeable) {
                    closeable.close();
                }
            }
        }
        return config;
    }

    @ApplicationConfig
    default Config applicationConfig(@ApplicationConfig ConfigOrigin configOrigin, @Tag(YamlConfigModule.class) Config reference) throws Exception {
        if (configOrigin instanceof FileConfigOrigin fileConfigOrigin) {
            try (var is = Files.newInputStream(fileConfigOrigin.path(), StandardOpenOption.READ)) {
                var config = YamlConfigFactory.fromYaml(configOrigin, is);
                return ConfigMergingUtils.merge(config, reference);
            }
        } else if (configOrigin instanceof ResourceConfigOrigin resourceConfigOrigin) {
            var connection = resourceConfigOrigin.url().openConnection();
            connection.connect();
            try (var is = connection.getInputStream()) {
                var config = YamlConfigFactory.fromYaml(configOrigin, is);
                return ConfigMergingUtils.merge(config, reference);
            } finally {
                if (connection instanceof AutoCloseable closeable) {
                    closeable.close();
                }
            }
        } else {
            return reference;
        }
    }
}
