package io.koraframework.camunda.zeebe.worker;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class ClasspathResourceUtilsTests {

    @Test
    void fileByName() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("some-file.txt");
        assertEquals(1, resources.size());
        for (ZeebeResourceDeployment.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void fileByRegex() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources(".*\\.txt");
        assertEquals(1, resources.size());
        for (ZeebeResourceDeployment.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void filesFromDirectory() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("bpm");
        assertEquals(4, resources.size());
        for (ZeebeResourceDeployment.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void filesFromJarDirectory() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("bpm-jar");
        assertEquals(
            Set.of("bpm-jar/Top.bpmn", "bpm-jar/table.dmn", "bpm-jar/sub/Nested.bpmn"),
            resources.stream().map(ZeebeResourceDeployment.Resource::name).collect(Collectors.toSet())
        );
    }

    @Test
    void fileByRegexFromJarDirectory() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("bpm-jar/.*\\.bpmn");
        assertEquals(
            Set.of("bpm-jar/Top.bpmn", "bpm-jar/sub/Nested.bpmn"),
            resources.stream().map(ZeebeResourceDeployment.Resource::name).collect(Collectors.toSet())
        );
    }

    @Test
    void fileByNameFromJar() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("in-jar.bpmn");
        assertEquals(List.of("in-jar.bpmn"), resources.stream().map(ZeebeResourceDeployment.Resource::name).toList());
    }

    @Test
    void fileByNameFromDirectory() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("bpm/ProcessEmpty.bpmn");
        assertEquals(1, resources.size());
        for (ZeebeResourceDeployment.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void fileByRegexFromDirectory() {
        List<ZeebeResourceDeployment.Resource> resources = ZeebeResourceDeployment.ClasspathResourceUtils.findResources("bpm/.*\\.bpmn");
        assertEquals(2, resources.size());
        for (ZeebeResourceDeployment.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }
}
