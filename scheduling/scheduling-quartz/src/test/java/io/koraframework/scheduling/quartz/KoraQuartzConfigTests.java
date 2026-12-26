package io.koraframework.scheduling.quartz;

import io.koraframework.config.common.mapper.ConfigValueMapper;
import io.koraframework.config.common.mapper.PropertiesConfigValueMapper;
import io.koraframework.config.common.util.ConfigMappingUtils;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.ConfigValue;
import io.koraframework.config.common.ConfigValueOrigin;
import io.koraframework.config.common.ConfigValuePath;
import io.koraframework.config.common.origin.SimpleConfigOrigin;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class KoraQuartzConfigTests {

    @Test
    void configDefaultsNotSame() throws Exception {
        var defaults = new Properties();
        try (var is = Thread.currentThread().getContextClassLoader().getResourceAsStream("org/quartz/quartz.properties")) {
            defaults.load(is);
        }

        var mockExtractor = Mockito.mock(ConfigValueMapper.class);
        var mockConfig = Mockito.mock(Config.class);
        ConfigValue stringValue = new ConfigValue.StringValue(ConfigValueOrigin.of(new SimpleConfigOrigin(""), ConfigValuePath.ROOT), "some");

        when(mockExtractor.map(any())).thenReturn(null);
        when(mockConfig.get(anyString())).thenReturn(stringValue);

        Properties properties = new QuartzModule() {}.quartzProperties(mockConfig, mockExtractor);

        assertNotEquals(defaults, properties);
    }

    @Test
    void quartzNameChanged() throws Exception {
        var mockExtractor = Mockito.mock(ConfigValueMapper.class);
        var mockConfig = Mockito.mock(Config.class);
        ConfigValue stringValue = new ConfigValue.StringValue(ConfigValueOrigin.of(new SimpleConfigOrigin(""), ConfigValuePath.ROOT), "some");

        when(mockExtractor.map(any())).thenReturn(null);
        when(mockConfig.get(anyString())).thenReturn(stringValue);

        QuartzModule quartzModule = new QuartzModule() {};
        Properties properties = quartzModule.quartzProperties(mockConfig, mockExtractor);
        KoraQuartzScheduler koraQuartzScheduler = quartzModule.koraQuartzScheduler(new KoraQuartzJobFactory(List.of()), properties, new QuartzConfig() {});
        koraQuartzScheduler.init();

        assertNotEquals("DefaultQuartzScheduler", koraQuartzScheduler.value().getSchedulerName());
    }

    @Test
    void numberAndBooleanPropertiesAreApplied() throws Exception {
        var config = ConfigMappingUtils.fromMap(Map.of("scheduling", Map.of("quartz", Map.of("properties", Map.of(
            "org.quartz.scheduler.instanceName", "typed-properties",
            "org.quartz.threadPool.threadCount", 3,
            "org.quartz.threadPool.makeThreadsDaemons", true
        )))));
        var quartzModule = new QuartzModule() {};
        var properties = quartzModule.quartzProperties(config, new PropertiesConfigValueMapper());
        var scheduler = quartzModule.koraQuartzScheduler(new KoraQuartzJobFactory(List.of()), properties, new QuartzConfig() {});

        scheduler.init();
        try {
            assertThat(Thread.getAllStackTraces().keySet())
                .filteredOn(thread -> thread.getName().startsWith("typed-properties_Worker-"))
                .hasSize(3)
                .allMatch(Thread::isDaemon);
        } finally {
            scheduler.release();
        }
    }
}
