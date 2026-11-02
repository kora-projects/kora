package io.koraframework.application.graph.internal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AotTrainingTest {

    @AfterEach
    void clear() {
        System.clearProperty("kora.aot.training.stageTimeout");
    }

    @Test
    void stageTimeoutIsTwoSecondsByDefault() {
        assertThat(AotTraining.stageTimeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void stageTimeoutAcceptsUnitsAndIso() {
        assertThat(AotTraining.parse("500ms")).isEqualTo(Duration.ofMillis(500));
        assertThat(AotTraining.parse("750")).isEqualTo(Duration.ofMillis(750));
        assertThat(AotTraining.parse("1.5s")).isEqualTo(Duration.ofMillis(1500));
        assertThat(AotTraining.parse("1m")).isEqualTo(Duration.ofMinutes(1));
        assertThat(AotTraining.parse("PT3S")).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void invalidStageTimeoutNamesTheProperty() {
        System.setProperty("kora.aot.training.stageTimeout", "soon");

        assertThatThrownBy(AotTraining::stageTimeout).hasMessageContaining("kora.aot.training.stageTimeout");
    }
}
