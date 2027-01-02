package io.koraframework.http.server.undertow.app;

import io.koraframework.common.annotation.FactoryModule;
import io.koraframework.common.annotation.KoraApp;
import io.koraframework.common.annotation.Tag;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.mapper.ConfigValueMapperModule;
import io.koraframework.config.common.util.ConfigMappingUtils;
import io.koraframework.http.server.undertow.UndertowHttpServerFactoryModule;
import io.koraframework.http.server.undertow.UndertowPublicHttpServerModule;

import java.util.Map;

@KoraApp
public interface PublicAndTaggedHttpServersApplication extends ConfigValueMapperModule, UndertowPublicHttpServerModule {

    final class Admin {}

    default Config config() {
        return ConfigMappingUtils.fromMap(Map.of(
            "httpServer", Map.of(
                "port", 0,
                "system", Map.of("port", 0)),
            "httpAdmin", Map.of("port", 0)));
    }

    @Tag(Admin.class)
    @FactoryModule
    default UndertowHttpServerFactoryModule adminHttpServer() {
        return new UndertowHttpServerFactoryModule("admin-http", "httpAdmin");
    }
}
