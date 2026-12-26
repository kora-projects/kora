package io.koraframework.config.common;

import io.koraframework.config.common.origin.ConfigOrigin;

public record SimpleConfig(ConfigOrigin origin, ConfigValue.ObjectValue root) implements Config {

}
