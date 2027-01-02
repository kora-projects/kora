package io.koraframework.http.server.undertow;

import io.koraframework.application.graph.ApplicationGraphDraw;
import io.koraframework.http.server.common.system.SystemApi;
import io.koraframework.http.server.undertow.app.PublicAndTaggedHttpServersApplication;
import org.junit.jupiter.api.Test;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class UndertowHttpServerMultiInstanceTest {

    @Test
    @SuppressWarnings("unchecked")
    void publicSystemAndTaggedServersStartOnSharedWorker() throws Exception {
        // the graph class is generated in the last processing round, so it can't be referenced directly
        var graphClass = Class.forName(PublicAndTaggedHttpServersApplication.class.getName() + "Graph");
        var draw = ((Supplier<ApplicationGraphDraw>) graphClass.getConstructor().newInstance()).get();
        assertThat(draw.findNodesByType(UndertowHttpServer.class, null)).hasSize(1);
        assertThat(draw.findNodesByType(UndertowHttpServer.class, SystemApi.class)).hasSize(1);
        assertThat(draw.findNodesByType(UndertowHttpServer.class, PublicAndTaggedHttpServersApplication.Admin.class)).hasSize(1);

        var graph = draw.init();
        graph.release();
    }
}
