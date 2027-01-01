package io.koraframework.config.common.util;

import io.koraframework.config.common.origin.ConfigOrigin;
import io.koraframework.config.common.origin.SimpleConfigOrigin;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.function.Function;

public final class ConfigOriginUtils {

    private ConfigOriginUtils() {}

    public static ConfigOrigin applicationConfigOrigin(String defaultResource,
                                                       Function<Path, ConfigOrigin> fileOrigin,
                                                       Function<URL, ConfigOrigin> resourceOrigin) throws URISyntaxException {
        var resource = System.getProperty("config.resource");
        int specified = 0;
        if (resource != null)
            specified += 1;
        var file = System.getProperty("config.file");
        if (file != null)
            specified += 1;

        if (specified == 0) {
            resource = defaultResource;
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
                return fileOrigin.apply(Path.of(resourceUrl.toURI()));
            }
            return resourceOrigin.apply(resourceUrl);
        } else {
            return fileOrigin.apply(Path.of(file));
        }
    }
}
