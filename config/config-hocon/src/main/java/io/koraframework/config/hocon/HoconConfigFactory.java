package io.koraframework.config.hocon;

import com.typesafe.config.ConfigException;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigList;
import com.typesafe.config.ConfigObject;
import com.typesafe.config.ConfigOriginFactory;
import com.typesafe.config.ConfigParseOptions;
import com.typesafe.config.ConfigRenderOptions;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.ConfigValue;
import io.koraframework.config.common.ConfigValuePath;
import io.koraframework.config.common.impl.SimpleConfig;
import io.koraframework.config.common.impl.SimpleConfigValueOrigin;
import io.koraframework.config.common.origin.ConfigOrigin;
import io.koraframework.config.common.origin.ContainerConfigOrigin;
import io.koraframework.config.common.origin.FileConfigOrigin;
import io.koraframework.config.common.origin.ResourceConfigOrigin;
import org.jspecify.annotations.Nullable;

import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

public final class HoconConfigFactory {

    private HoconConfigFactory() {}

    public static Config fromHocon(ConfigOrigin origin, com.typesafe.config.Config config) {
        var object = config.root();
        var path = ConfigValuePath.root();

        var value = toObject(origin, object, path);
        return new SimpleConfig(origin, value);
    }

    @Nullable
    private static ConfigValue<?> toValue(ConfigOrigin origin, com.typesafe.config.ConfigValue object, ConfigValuePath path) {
        try {
            return switch (object.valueType()) {
                case OBJECT -> toObject(origin, (ConfigObject) object, path);
                case LIST -> toArray(origin, (ConfigList) object, path);
                case NUMBER -> new ConfigValue.NumberValue(new SimpleConfigValueOrigin(origin, path), toNumber(object));
                case BOOLEAN -> new ConfigValue.BooleanValue(new SimpleConfigValueOrigin(origin, path), (Boolean) object.unwrapped());
                case NULL -> null;
                case STRING -> new ConfigValue.StringValue(new SimpleConfigValueOrigin(origin, path), (String) object.unwrapped());
            };
        } catch (ConfigException.NotResolved notResolved) {
            return new ConfigValue.StringValue(new SimpleConfigValueOrigin(origin, path), object.render(ConfigRenderOptions.concise().setJson(false)));
        }
    }

    private static Number toNumber(com.typesafe.config.ConfigValue object) {
        var number = (Number) object.unwrapped();
        // typesafe config parses fractional numbers as double (or long when the double is whole);
        // its string form is the source text with every digit, so use it when the parsed number lost some
        try {
            var exact = new BigDecimal(object.atKey("value").getString("value"));
            if (exact.compareTo(new BigDecimal(number.toString())) != 0) {
                return exact;
            }
        } catch (NumberFormatException ignored) {
            // keep the parsed number
        }
        return number;
    }

    private static ConfigValue.ObjectValue toObject(ConfigOrigin origin, ConfigObject object, ConfigValuePath path) {
        var result = new LinkedHashMap<String, ConfigValue<?>>();
        for (var entry : object.entrySet()) {
            var value = toValue(origin, entry.getValue(), path.child(entry.getKey()));
            if (value != null) {
                result.put(entry.getKey(), value);
            }
        }

        return new ConfigValue.ObjectValue(new SimpleConfigValueOrigin(origin, path), result);
    }

    private static ConfigValue.ArrayValue toArray(ConfigOrigin origin, ConfigList list, ConfigValuePath path) {
        var result = new ArrayList<ConfigValue<?>>(list.size());
        for (var i = 0; i < list.size(); i++) {
            var configValue = list.get(i);
            result.add(toValue(origin, configValue, path.child(i)));
        }
        return new ConfigValue.ArrayValue(new SimpleConfigValueOrigin(origin, path), List.copyOf(result));
    }

    static ConfigOrigin fileOrigin(Path path) {
        var primary = new FileConfigOrigin(path);
        return withIncludes(primary, includedFiles(options -> ConfigFactory.parseFile(path.toFile(), options)));
    }

    static ConfigOrigin resourceOrigin(URL url) {
        var primary = new ResourceConfigOrigin(url);
        return withIncludes(primary, includedFiles(options -> parseResource(url, options)));
    }

    /**
     * @return classpath name of the resource with the application config
     */
    static String applicationResource() {
        var resource = System.getProperty("config.resource", "application.conf");
        return resource.startsWith("/") ? resource.substring(1) : resource;
    }

    /**
     * Reads the resource as HOCON; its relative includes are looked up on the classpath, first in the folder of the resource and then at the root.
     * The folder is known only for the resource with the application config, includes of any other one are looked up at the root.
     */
    static com.typesafe.config.Config parseResource(URL url, ConfigParseOptions options) {
        try {
            var connection = url.openConnection();
            connection.connect();
            var resourceOptions = withFolderIncludes(url, options).setOriginDescription(url.toExternalForm());
            try (var reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                return ConfigFactory.parseReader(reader, resourceOptions);
            } finally {
                if (connection instanceof AutoCloseable closeable) {
                    closeable.close();
                }
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConfigException.IO(ConfigOriginFactory.newURL(url), "Config resource can't be read: " + e.getMessage(), e);
        }
    }

    private static ConfigParseOptions withFolderIncludes(URL url, ConfigParseOptions options) {
        var resource = applicationResource();
        var resourceUrl = options.getClassLoader().getResource(resource);
        if (resourceUrl == null || !resourceUrl.toExternalForm().equals(url.toExternalForm())) {
            return options;
        }
        return ResourceConfigIncluder.addTo(options, resource);
    }

    private static ConfigOrigin withIncludes(ConfigOrigin primary, List<FileConfigOrigin> includedFiles) {
        if (includedFiles.isEmpty()) {
            return primary;
        }
        var origins = new ArrayList<ConfigOrigin>();
        origins.add(primary);
        origins.addAll(includedFiles);
        return new ContainerConfigOrigin(origins);
    }

    private static List<FileConfigOrigin> includedFiles(Consumer<ConfigParseOptions> parse) {
        var includer = new TrackingConfigIncluder();
        var options = ConfigParseOptions.defaults().setIncluder(includer);
        parse.accept(options);
        var includedFiles = new ArrayList<FileConfigOrigin>();
        for (var includedFile : includer.getIncludedFiles()) {
            includedFiles.add(new FileConfigOrigin(includedFile));
        }
        return includedFiles;
    }
}
