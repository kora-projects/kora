package io.koraframework.config.hocon;

import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigIncludeContext;
import com.typesafe.config.ConfigIncluder;
import com.typesafe.config.ConfigIncluderClasspath;
import com.typesafe.config.ConfigIncluderFile;
import com.typesafe.config.ConfigIncluderURL;
import com.typesafe.config.ConfigObject;
import com.typesafe.config.ConfigParseOptions;
import com.typesafe.config.ConfigSyntax;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.net.URL;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A {@link ConfigIncluder} for a classpath resource in a folder. {@code include "name"} takes the resource next to the
 * including one and, when there is none, the resource at the classpath root, the same way HOCON resolves an include of a file.
 * <p>
 * A resource that is already being read is not taken from the folder again, so {@code include "application"}
 * in {@code prod/application.conf} reads {@code application.conf} of the classpath root.
 * <p>
 * One instance serves the includes of one resource. Resources from the folder are read with an instance of their own,
 * everything else is read with the default includer, or with the one the options already had.
 */
final class ResourceConfigIncluder implements ConfigIncluder, ConfigIncluderFile, ConfigIncluderURL, ConfigIncluderClasspath {

    private final String folder;
    private final Set<String> reading;
    private @Nullable ConfigIncluder delegate;

    private ResourceConfigIncluder(String resource, Set<String> reading, @Nullable ConfigIncluder delegate) {
        this.folder = resource.substring(0, resource.lastIndexOf('/') + 1);
        this.reading = new HashSet<>(reading);
        this.reading.add(resource);
        this.delegate = delegate;
    }

    /**
     * @param resource name of the resource that is going to be read with the options
     */
    static ConfigParseOptions addTo(ConfigParseOptions options, String resource) {
        if (resource.indexOf('/') < 0) {
            return options;
        }
        return options.setIncluder(new ResourceConfigIncluder(resource, Set.of(), options.getIncluder()));
    }

    @Override
    public ConfigIncluder withFallback(ConfigIncluder fallback) {
        if (this.delegate == null) {
            this.delegate = fallback;
        } else if (this.delegate != fallback) {
            this.delegate = this.delegate.withFallback(fallback);
        }
        return this;
    }

    @Override
    public ConfigObject include(ConfigIncludeContext context, String what) {
        if (TrackingConfigIncluder.isUrl(what)) {
            return this.delegate().include(context.setParseOptions(this.delegateOptions(context)), what);
        }
        var options = this.delegateOptions(context);
        var names = TrackingConfigIncluder.fileNames(what);
        if (names.contains(what)) {
            options = options.setSyntax(ConfigSyntax.CONF);
        }
        ConfigObject included = null;
        for (var name : names) {
            var config = this.parse(name, options);
            if (config != null) {
                included = included == null ? config.root() : included.withFallback(config.root());
            }
        }
        return included != null ? included : ConfigFactory.parseResourcesAnySyntax(rootName(what), options).root();
    }

    @Override
    public ConfigObject includeFile(ConfigIncludeContext context, File what) {
        var options = this.delegateOptions(context);
        if (this.delegate() instanceof ConfigIncluderFile fileIncluder) {
            return fileIncluder.includeFile(context.setParseOptions(options), what);
        }
        return ConfigFactory.parseFileAnySyntax(what, options).root();
    }

    @Override
    public ConfigObject includeURL(ConfigIncludeContext context, URL what) {
        return ConfigFactory.parseURL(what, this.delegateOptions(context)).root();
    }

    @Override
    public ConfigObject includeResources(ConfigIncludeContext context, String what) {
        return ConfigFactory.parseResourcesAnySyntax(what, this.delegateOptions(context)).root();
    }

    private @Nullable Config parse(String name, ConfigParseOptions options) {
        var loader = options.getClassLoader();
        var sibling = this.folder + name;
        if (!name.startsWith("/") && !this.reading.contains(sibling) && loader.getResource(sibling) != null) {
            return ConfigFactory.parseResources(sibling, options.setIncluder(new ResourceConfigIncluder(sibling, this.reading, this.delegate)));
        }
        var root = rootName(name);
        return loader.getResource(root) == null ? null : ConfigFactory.parseResources(root, options);
    }

    private ConfigIncluder delegate() {
        return Objects.requireNonNull(this.delegate);
    }

    private ConfigParseOptions delegateOptions(ConfigIncludeContext context) {
        return context.parseOptions().setIncluder(this.delegate());
    }

    private static String rootName(String name) {
        return name.startsWith("/") ? name.substring(1) : name;
    }
}
