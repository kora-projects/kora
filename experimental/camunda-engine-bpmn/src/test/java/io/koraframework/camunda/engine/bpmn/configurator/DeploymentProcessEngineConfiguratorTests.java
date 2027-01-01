package io.koraframework.camunda.engine.bpmn.configurator;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import io.koraframework.camunda.engine.bpmn.$CamundaEngineBpmnConfig_DeploymentConfig_ConfigValueMapper;
import io.koraframework.camunda.engine.bpmn.CamundaEngineBpmnConfig;
import io.koraframework.test.postgres.PostgresParams;
import io.koraframework.test.postgres.PostgresTestContainer;
import org.camunda.bpm.engine.ProcessEngineConfiguration;
import org.camunda.bpm.engine.ProcessEngineException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith({PostgresTestContainer.class})
class DeploymentProcessEngineConfiguratorTests {

    @Test
    void failedDelayedDeploymentIsLogged(PostgresParams params) throws InterruptedException {
        var config = Mockito.mock(CamundaEngineBpmnConfig.class);
        Mockito.when(config.deployment()).thenReturn(new $CamundaEngineBpmnConfig_DeploymentConfig_ConfigValueMapper.DeploymentConfig_Impl(
            null, "MyDep", false, List.of("classpath:bpm-broken"), Duration.ofMillis(10)
        ));
        var engine = ProcessEngineConfiguration.createStandaloneProcessEngineConfiguration()
            .setJdbcDriver("org.postgresql.Driver")
            .setJdbcUrl(params.jdbcUrl())
            .setJdbcUsername(params.user())
            .setJdbcPassword(params.password())
            .setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE)
            .buildProcessEngine();

        var errors = new LinkedBlockingQueue<ILoggingEvent>();
        var appender = new AppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                if (event.getLevel() == Level.ERROR) {
                    errors.add(event);
                }
            }
        };
        appender.start();
        var log = (Logger) LoggerFactory.getLogger(DeploymentProcessEngineConfigurator.class);
        log.addAppender(appender);
        try {
            new DeploymentProcessEngineConfigurator(config).setup(engine);

            var error = errors.poll(30, TimeUnit.SECONDS);
            assertThat(error).isNotNull();
            assertThat(error.getFormattedMessage()).isEqualTo("Camunda Configurator deploying [bpm-broken] resources failed");
            assertThat(error.getThrowableProxy()).isInstanceOfSatisfying(ThrowableProxy.class, proxy -> assertThat(proxy.getThrowable())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("serviceTask"));
        } finally {
            log.detachAppender(appender);
            engine.close();
        }
    }
}
