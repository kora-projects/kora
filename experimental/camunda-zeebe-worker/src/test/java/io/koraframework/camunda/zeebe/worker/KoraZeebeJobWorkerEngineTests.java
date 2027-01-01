package io.koraframework.camunda.zeebe.worker;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.FinalCommandStep;
import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.api.worker.JobClient;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KoraZeebeJobWorkerEngineTests {

    @Test
    void startFailureMessageContainsTheReason() {
        var failure = new IllegalArgumentException("no telemetry for this worker");
        KoraJobWorker worker = new KoraJobWorker() {
            @Override
            public String type() {
                return "foo";
            }

            @Override
            public FinalCommandStep<?> handle(JobClient client, ActivatedJob job) {
                return client.newCompleteCommand(job);
            }
        };
        var engine = new KoraZeebeJobWorkerEngine(
            Mockito.mock(CamundaClient.class),
            List.of(worker),
            Mockito.mock(ZeebeClientConfig.class),
            new ZeebeWorkerConfig() {},
            config -> {
                throw new UnsupportedOperationException();
            },
            (config, workerType) -> {
                throw failure;
            },
            null
        );

        assertThatThrownBy(engine::init)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Zeebe JobWorker 'foo' failed to start, due to: no telemetry for this worker")
            .hasCause(failure);
    }
}
