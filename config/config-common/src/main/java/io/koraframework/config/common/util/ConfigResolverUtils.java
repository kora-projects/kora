package io.koraframework.config.common.util;

import io.koraframework.config.common.Config;
import io.koraframework.config.common.ConfigValue;
import io.koraframework.config.common.ConfigValuePath;
import io.koraframework.config.common.impl.SimpleConfig;
import io.koraframework.config.common.origin.EnvironmentOrigin;
import io.koraframework.config.common.origin.SystemPropertiesOrigin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class ConfigResolverUtils {

    private ConfigResolverUtils() { }

    private record ResolveContext(Config root, ArrayDeque<ConfigValue.StringValue> chain, boolean resolveProperties) {}

    public static Config resolve(Config config) {
        var resolveSystemProperty = System.getenv("KORA_SYSTEM_PROPERTIES_RESOLVE_ENABLED");
        if (resolveSystemProperty == null) {
            resolveSystemProperty = System.getProperty("kora.system.properties.resolve.enabled", "true");
        }
        var ctx = new ResolveContext(config, new ArrayDeque<>(), Boolean.parseBoolean(resolveSystemProperty));
        var newRoot = resolve(ctx, config.root());
        if (newRoot == config.root()) {
            return config;
        }
        return new SimpleConfig(config.origin(), newRoot);
    }

    private static ConfigValue.ObjectValue resolve(ResolveContext ctx, ConfigValue.ObjectValue object) {
        var newContent = new LinkedHashMap<String, ConfigValue<?>>();
        var changed = false;
        for (var entry : object) {
            var key = entry.getKey();
            var value = entry.getValue();
            var newValue = resolve(ctx, value);
            newContent.put(key, newValue);
            if (newValue != value) {
                changed = true;
            }
        }
        if (!changed) {
            return object;
        }
        return new ConfigValue.ObjectValue(object.origin(), newContent);
    }

    private static ConfigValue.ArrayValue resolve(ResolveContext ctx, ConfigValue.ArrayValue array) {
        var newContent = new ArrayList<ConfigValue<?>>(array.value().size());
        var changed = false;
        for (var value : array) {
            var newValue = resolve(ctx, value);
            newContent.add(newValue);
            if (newValue != value) {
                changed = true;
            }
        }
        if (!changed) {
            return array;
        }
        return new ConfigValue.ArrayValue(array.origin(), newContent);
    }

    private static ConfigValue<?> resolve(ResolveContext ctx, ConfigValue<?> value) {
        if (value instanceof ConfigValue.ObjectValue objectValue) {
            return resolve(ctx, objectValue);
        }
        if (value instanceof ConfigValue.ArrayValue arrayValue) {
            return resolve(ctx, arrayValue);
        }
        if (value instanceof ConfigValue.NumberValue) {
            return value;
        }
        if (value instanceof ConfigValue.BooleanValue) {
            return value;
        }
        if (value instanceof ConfigValue.NullValue) {
            return value;
        }
        if (value instanceof ConfigValue.StringValue stringValue) {
            if (ctx.chain().stream().anyMatch(resolving -> resolving == stringValue)) {
                throw referenceCycle(ctx, stringValue);
            }
            ctx.chain().push(stringValue);
            try {
                return resolve(ctx, stringValue);
            } finally {
                ctx.chain().pop();
            }
        }
        throw new IllegalStateException("Kora internal error: unsupported config value type during reference resolution: " + value.getClass());
    }

    private static ConfigValue<?> resolve(ResolveContext ctx, ConfigValue.StringValue stringValue) {
        if (stringValue.origin().config() instanceof EnvironmentOrigin) {
            return stringValue;
        } else if (stringValue.origin().config() instanceof SystemPropertiesOrigin) {
            if (!ctx.resolveProperties()) {
                return stringValue;
            }
        }

        enum Token {STRING, REFERENCE, REFERENCE_DEFAULT_VALUE, REFERENCE_NULLABLE}

        var buf = stringValue.value().toCharArray();
        var parts = new ArrayList<ConfigValue<?>>();
        var token = Token.STRING;
        var tokenStart = 0;
        var prevTokenStart = 0;
        for (int i = 0; i < buf.length; i++) {
            var c = buf[i];
            if (c == '$' && buf.length > i + 2 && buf[i + 1] == '{' && (i == 0 || buf[i - 1] != '\\')) {
                if (token == Token.STRING) {
                    token = buf[i + 2] == '?'
                        ? Token.REFERENCE_NULLABLE
                        : Token.REFERENCE;

                    var strLen = i - tokenStart;
                    if (strLen > 0) {
                        parts.add(new ConfigValue.StringValue(stringValue.origin(), new String(buf, tokenStart, strLen)));
                    }
                    i++;
                    prevTokenStart = tokenStart;
                    tokenStart = i + 1;
                    if (token == Token.REFERENCE_NULLABLE) {
                        tokenStart++;
                    }
                    continue;
                }
                continue;
            }
            if (c == ':' && token == Token.REFERENCE) {
                token = Token.REFERENCE_DEFAULT_VALUE;
                prevTokenStart = tokenStart;
                tokenStart = i + 1;
                continue;
            }
            if (c == '}') {
                if (token == Token.REFERENCE) {
                    var ref = new String(buf, tokenStart, i - tokenStart);
                    var path = ConfigValuePath.parse(ref);
                    var value = referenced(ctx, stringValue, path);
                    if (value instanceof ConfigValue.NullValue) {
                        throw unresolvedReference(stringValue, ref);
                    } else {
                        parts.add(resolve(ctx, value));
                    }
                    prevTokenStart = tokenStart;
                    tokenStart = i + 1;
                    token = Token.STRING;
                    continue;
                }
                if (token == Token.REFERENCE_NULLABLE) {
                    var ref = new String(buf, tokenStart, i - tokenStart);
                    var path = ConfigValuePath.parse(ref);
                    var value = referenced(ctx, stringValue, path);
                    if (value instanceof ConfigValue.NullValue) {
                        parts.add(value);
                    } else {
                        parts.add(resolve(ctx, value));
                    }
                    prevTokenStart = tokenStart;
                    tokenStart = i + 1;
                    token = Token.STRING;
                    continue;
                }
                if (token == Token.REFERENCE_DEFAULT_VALUE) {
                    var ref = new String(buf, prevTokenStart, tokenStart - prevTokenStart - 1);
                    var defaultValue = new String(buf, tokenStart, i - tokenStart);
                    var path = ConfigValuePath.parse(ref);
                    var value = referenced(ctx, stringValue, path);
                    if (value instanceof ConfigValue.NullValue) {
                        parts.add(resolve(ctx, new ConfigValue.StringValue(stringValue.origin(), defaultValue)));
                    } else {
                        parts.add(resolve(ctx, value));
                    }
                    prevTokenStart = tokenStart;
                    tokenStart = i + 1;
                    token = Token.STRING;
                    continue;
                }
            }
        }
        if (parts.size() == 0) {
            return stringValue;
        }
        if (tokenStart < buf.length) {
            parts.add(new ConfigValue.StringValue(stringValue.origin(), new String(buf, tokenStart, buf.length - tokenStart)));
        }
        if (parts.size() == 1) {
            return parts.get(0);
        }
        var sb = new StringBuilder();
        for (var part : parts) {
            if (part instanceof ConfigValue.StringValue strValue) {
                sb.append(strValue.value());
            } else if (part instanceof ConfigValue.NumberValue numberValue) {
                sb.append(numberValue.value());
            } else if (part instanceof ConfigValue.NullValue) {
                // optional value ignored
            } else {
                throw new IllegalStateException("Config reference at path '%s' in origin '%s' resolved to %s, but only string, number, or nullable values can be embedded into a string".formatted(
                    stringValue.origin().path(), stringValue.origin().config().description(), part.getClass().getSimpleName()));
            }
        }
        var value = sb.toString();
        return new ConfigValue.StringValue(stringValue.origin(), value);
    }

    private static ConfigValue<?> referenced(ResolveContext ctx, ConfigValue.StringValue stringValue, ConfigValuePath path) {
        var value = ctx.root().get(path);
        return value == stringValue ? new ConfigValue.NullValue(stringValue.origin()) : value;
    }

    private static RuntimeException referenceCycle(ResolveContext ctx, ConfigValue.StringValue stringValue) {
        var cycle = new StringBuilder();
        for (var it = ctx.chain().descendingIterator(); it.hasNext(); ) {
            cycle.append(it.next().origin().path()).append(" -> ");
        }
        cycle.append(stringValue.origin().path());
        return new IllegalStateException("Config reference cycle detected in origin '%s': %s".formatted(
            stringValue.origin().config().description(), cycle));
    }

    private static RuntimeException unresolvedReference(ConfigValue.StringValue stringValue, String ref) {
        return new IllegalStateException("Config reference '${%s}' cannot be resolved at path '%s' in origin '%s'; define '%s', make it optional with ${?%s}, or provide a default with ${%s:default}".formatted(
            ref, stringValue.origin().path(), stringValue.origin().config().description(), ref, ref, ref));
    }
}
