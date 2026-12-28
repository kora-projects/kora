package io.koraframework.annotation.processor.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.annotation.processing.Filer;
import javax.annotation.processing.ProcessingEnvironment;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BuildEnvironmentTest {

    @TempDir
    Path buildDir;

    @Test
    void logFileNameHas24HourClock() throws Exception {
        var resource = Mockito.mock(FileObject.class);
        Mockito.when(resource.toUri()).thenReturn(buildDir.resolve("generated/sources/annotationProcessor/java/main/out").toUri());
        var filer = Mockito.mock(Filer.class);
        Mockito.when(filer.getResource(StandardLocation.SOURCE_OUTPUT, "", "out")).thenReturn(resource);
        var processingEnv = Mockito.mock(ProcessingEnvironment.class);
        Mockito.when(processingEnv.getFiler()).thenReturn(filer);
        Mockito.when(processingEnv.getOptions()).thenReturn(Map.of());
        var night = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
        var afternoon = night.plusHours(12);

        try (var dateTime = Mockito.mockStatic(LocalDateTime.class, Mockito.CALLS_REAL_METHODS)) {
            dateTime.when(LocalDateTime::now).thenReturn(night, afternoon);
            BuildEnvironment.init(processingEnv);
            BuildEnvironment.close();
            BuildEnvironment.init(processingEnv);
            BuildEnvironment.close();
        }

        assertThat(buildDir.resolve("kora/log")).isDirectoryContaining("glob:**/2026-01-02T03-04-05.log");
        assertThat(buildDir.resolve("kora/log")).isDirectoryContaining("glob:**/2026-01-02T15-04-05.log");
    }
}
