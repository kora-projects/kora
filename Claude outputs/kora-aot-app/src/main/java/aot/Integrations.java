package aot;

import io.koraframework.camunda.zeebe.worker.annotation.JobWorker;
import io.koraframework.common.annotation.Component;
import io.koraframework.common.annotation.Root;
import io.koraframework.common.annotation.Tag;
import io.koraframework.config.common.Config;
import io.koraframework.config.common.mapper.ConfigValueMapper;
import io.koraframework.generated.grpc.Message;
import io.koraframework.generated.grpc.UserServiceGrpc;
import io.koraframework.jms.telemetry.JmsConsumerTelemetryFactory;
import io.koraframework.jms.JmsListenerContainerConfig;
import io.koraframework.jms.JmsMessageListenerContainer;
import io.koraframework.resilient.distributed.ratelimiter.annotation.RateLimiterDistributedSpec;
import io.koraframework.resilient.ratelimiter.RateLimiter;
import io.koraframework.s3.client.kora.annotation.S3;
import io.koraframework.scheduling.quartz.annotation.ScheduleQuartzWithCron;
import io.grpc.stub.StreamObserver;
import org.apache.activemq.ActiveMQConnectionFactory;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;

import javax.jms.ConnectionFactory;

/**
 * Components of the modules not covered by {@link Services}: JMS, gRPC, distributed resilience, Quartz,
 * the Kora S3 client, Camunda 7 and Zeebe.
 */
public interface Integrations {

    final class JmsQueue {}

    default ConnectionFactory jmsConnectionFactory() {
        return new ActiveMQConnectionFactory("tcp://127.0.0.1:61616");
    }

    @Tag(JmsQueue.class)
    default JmsListenerContainerConfig jmsListenerConfig(Config config, ConfigValueMapper<JmsListenerContainerConfig> mapper) {
        return mapper.mapOrThrow(config.get("jms.listener"));
    }

    @Root
    default JmsMessageListenerContainer jmsListener(ConnectionFactory connectionFactory, @Tag(JmsQueue.class) JmsListenerContainerConfig config,
                                                    JmsConsumerTelemetryFactory telemetryFactory) {
        return new JmsMessageListenerContainer(connectionFactory, config, (session, message) -> {}, telemetryFactory);
    }

    @RateLimiterDistributedSpec("resilient.ratelimiter.shared")
    interface SharedLimiter extends RateLimiter {}

    @S3.Client("my")
    @S3.Bucket(".bucket")
    interface KoraS3Client {
        @S3.Get("{key}")
        byte[] get(String key);

        @S3.Put("{key}")
        String put(String key, byte[] value);
    }

    @Component
    final class GrpcUserService extends UserServiceGrpc.UserServiceImplBase {
        @Override
        public void createUser(Message.RequestEvent request, StreamObserver<Message.ResponseEvent> responseObserver) {
            responseObserver.onNext(Message.ResponseEvent.newBuilder().build());
            responseObserver.onCompleted();
        }
    }

    @Component
    final class QuartzJobs {
        @ScheduleQuartzWithCron("0 0 0 1 1 ? 2099")
        void yearly() {}
    }

    @Component
    final class LoggerDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {}
    }

    @Component
    final class ZeebeWorkers {
        @JobWorker("foo")
        public void foo() {}

        @JobWorker("bar")
        public void bar() {}

        @JobWorker("fail")
        public void fail() {}
    }

    @Root
    @Component
    final class AllIntegrations {
        public AllIntegrations(SharedLimiter limiter, KoraS3Client s3, UserServiceGrpc.UserServiceBlockingStub grpcClient,
                               LoggerDelegate delegate) {}
    }
}
