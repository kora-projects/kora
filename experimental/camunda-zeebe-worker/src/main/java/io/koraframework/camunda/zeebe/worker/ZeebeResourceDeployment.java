package io.koraframework.camunda.zeebe.worker;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.DeployResourceCommandStep1;
import io.camunda.client.api.response.DeploymentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.koraframework.application.graph.Lifecycle;
import io.koraframework.common.util.ClasspathResourceUtils;
import io.koraframework.common.util.TimeUtils;

import java.lang.invoke.MethodHandles;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class ZeebeResourceDeployment implements Lifecycle {

    private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

    private final CamundaClient client;
    private final ZeebeClientConfig.DeploymentConfig deploymentConfig;

    public ZeebeResourceDeployment(CamundaClient client,
                                   ZeebeClientConfig.DeploymentConfig deploymentConfig) {
        this.client = client;
        this.deploymentConfig = deploymentConfig;
    }

    @Override
    public void init() throws Exception {
        final List<String> locations = deploymentConfig.resources();
        if (!locations.isEmpty()) {
            logger.debug("Zeebe resources deploying...");
            final long started = TimeUtils.started();

            final Set<String> normalizedLocations = locations.stream()
                .map(location -> {
                    if (location.startsWith("classpath:")) {
                        return location.substring(10);
                    } else {
                        logger.warn("Only locations with `classpath:` prefix are supported, skipping unsupported resource location: {}", location);
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

            final List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, normalizedLocations);
            logger.info("Paths {} and resources {}", normalizedLocations, resources);
            if (!resources.isEmpty()) {
                var deployResourceCommand = client.newDeployResourceCommand();

                DeployResourceCommandStep1.DeployResourceCommandStep2 finalCommand = null;
                for (var resource : resources) {
                    try (var res = resource; var is = res.asInputStream()) {
                        finalCommand = deployResourceCommand.addResourceStream(is, resource.name());
                    }
                }

                if (finalCommand != null) {
                    final DeploymentEvent deploymentEvent = finalCommand.send().get(deploymentConfig.timeout().toMillis(), TimeUnit.MILLISECONDS);
                    final List<String> deployments = Stream.concat(deploymentEvent.getDecisionRequirements().stream()
                                .map(req -> String.format("Decision:<%s:%d>", req.getDmnDecisionRequirementsId(), req.getVersion())),
                            deploymentEvent.getProcesses().stream()
                                .map(process -> String.format("Process:<%s:%d>", process.getBpmnProcessId(), process.getVersion())))
                        .toList();

                    logger.info("Zeebe resources {} deployed in {}", deployments, TimeUtils.tookForLogging(started));
                }
            } else {
                logger.debug("Zeebe no resources found for deployment in {}", locations);
            }
        }
    }

    @Override
    public void release() {
        // do nothing
    }
}
