package io.koraframework.config.common;

import io.koraframework.config.common.origin.ConfigOrigin;

public record SimpleConfigValueOrigin(ConfigOrigin config, ConfigValuePath path) implements ConfigValueOrigin {
}
