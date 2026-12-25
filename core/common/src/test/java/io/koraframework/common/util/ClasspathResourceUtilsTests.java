package io.koraframework.common.util;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class ClasspathResourceUtilsTests {

    private static final Logger logger = LoggerFactory.getLogger(ClasspathResourceUtilsTests.class);

    @Test
    void fileByName() {
        List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, "some-file.txt");
        assertEquals(1, resources.size());
        for (ClasspathResourceUtils.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void fileByRegex() {
        List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, ".*\\.txt");
        assertEquals(1, resources.size());
        for (ClasspathResourceUtils.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void filesFromDirectory() {
        List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, "bpm");
        assertEquals(4, resources.size());
        for (ClasspathResourceUtils.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void fileByNameFromDirectory() {
        List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, "bpm/ProcessEmpty.bpmn");
        assertEquals(1, resources.size());
        for (ClasspathResourceUtils.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }

    @Test
    void fileByRegexFromDirectory() {
        List<ClasspathResourceUtils.Resource> resources = ClasspathResourceUtils.findResources(logger, "bpm/.*\\.bpmn");
        assertEquals(2, resources.size());
        for (ClasspathResourceUtils.Resource resource : resources) {
            assertNotNull(resource.name());
            assertNotNull(resource.path());
            assertNotNull(resource.asInputStream());
        }
    }
}
