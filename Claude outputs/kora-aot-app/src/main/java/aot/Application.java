package aot;

import io.koraframework.application.graph.KoraApplication;
import io.koraframework.cache.redis.lettuce.LettuceRedisCacheModule;
import io.koraframework.camunda.engine.bpmn.CamundaEngineBpmnModule;
import io.koraframework.camunda.rest.undertow.CamundaRestUndertowModule;
import io.koraframework.camunda.zeebe.worker.ZeebeWorkerModule;
import io.koraframework.common.annotation.KoraApp;
import io.koraframework.config.hocon.HoconConfigModule;
import io.koraframework.database.cassandra.CassandraDatabaseModule;
import io.koraframework.database.flyway.FlywayJdbcDatabaseModule;
import io.koraframework.database.jdbc.postgres.PostgresJdbcDatabaseModule;
import io.koraframework.database.liquibase.LiquibaseJdbcDatabaseModule;
import io.koraframework.grpc.client.GrpcClientModule;
import io.koraframework.grpc.server.GrpcServerModule;
import io.koraframework.http.client.apache.ApacheHttpClientModule;
import io.koraframework.http.server.undertow.UndertowPublicHttpServerModule;
import io.koraframework.jms.JmsConsumerModule;
import io.koraframework.json.common.JsonModule;
import io.koraframework.kafka.common.KafkaModule;
import io.koraframework.logging.logback.LogbackModule;
import io.koraframework.micrometer.module.MetricsModule;
import io.koraframework.opentelemetry.tracing.exporter.grpc.OpentelemetryGrpcExporterModule;
import io.koraframework.resilient.ResilientModule;
import io.koraframework.resilient.distributed.LettuceDistributedResilientModule;
import io.koraframework.s3.client.aws.AwsS3ClientModule;
import io.koraframework.s3.client.kora.KoraS3ClientModule;
import io.koraframework.scheduling.db.scheduler.DbSchedulerModule;
import io.koraframework.scheduling.jdk.SchedulingJdkModule;
import io.koraframework.scheduling.quartz.QuartzModule;

/**
 * Every Kora module that talks to an external system. Started with -Dkora.aot.training=true it exits right after init.
 */
@KoraApp
public interface Application extends
    HoconConfigModule,
    LogbackModule,
    JsonModule,
    MetricsModule,
    OpentelemetryGrpcExporterModule,
    UndertowPublicHttpServerModule,
    ApacheHttpClientModule,
    PostgresJdbcDatabaseModule,
    FlywayJdbcDatabaseModule,
    LiquibaseJdbcDatabaseModule,
    CassandraDatabaseModule,
    KafkaModule,
    JmsConsumerModule,
    LettuceRedisCacheModule,
    ResilientModule,
    LettuceDistributedResilientModule,
    AwsS3ClientModule,
    KoraS3ClientModule,
    SchedulingJdkModule,
    DbSchedulerModule,
    QuartzModule,
    GrpcServerModule,
    GrpcClientModule,
    CamundaEngineBpmnModule,
    CamundaRestUndertowModule,
    ZeebeWorkerModule,
    Integrations {

    static void main(String[] args) {
        KoraApplication.run(ApplicationGraph::graph);
    }
}
