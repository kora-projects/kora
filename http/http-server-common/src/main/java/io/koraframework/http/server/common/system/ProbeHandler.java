package io.koraframework.http.server.common.system;

import io.koraframework.application.graph.All;
import io.koraframework.application.graph.PromiseOf;
import io.koraframework.http.common.body.HttpBody;
import io.koraframework.http.server.common.request.HttpServerRequest;
import io.koraframework.http.server.common.response.HttpServerResponse;
import io.koraframework.http.server.common.response.HttpServerResponseException;
import io.koraframework.http.server.common.request.HttpServerRequestHandler;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.*;

public abstract class ProbeHandler<Probe, ProbeFailure> implements HttpServerRequestHandler {

    private final All<PromiseOf<Probe>> probes;

    protected ProbeHandler(All<PromiseOf<Probe>> probes) {
        this.probes = probes;
    }

    @Override
    public String method() {
        return "GET";
    }

    @Override
    public final HttpServerResponse handle(HttpServerRequest request) throws Exception {
        return this.handleProbes(probes);
    }

    @Nullable
    protected abstract ProbeFailure performProbe(Probe probe) throws Exception;

    protected abstract String getMessage(ProbeFailure failure);

    private HttpServerResponse handleProbes(All<PromiseOf<Probe>> probes) {
        var probesList = new ArrayList<PromiseOf<Probe>>();
        for (var probe : probes) {
            probesList.add(probe);
        }
        if (probesList.isEmpty()) {
            return HttpServerResponse.of(200, HttpBody.plaintext("OK"));
        }
        var futures = new CompletableFuture<?>[probesList.size()];
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (int i = 0; i < futures.length; i++) {
                var optional = probesList.get(i).get();
                if (optional.isEmpty()) {
                    return HttpServerResponse.of(503, HttpBody.plaintext("Probe is not ready yet"));
                }
                var probe = optional.get();
                try {
                    var probeResult = CompletableFuture.supplyAsync(() -> {
                        try {
                            return performProbe(probe);
                        } catch (Exception e) {
                            throw new CompletionException(e);
                        }
                    }, executor);
                    var future = new CompletableFuture<@Nullable String>();
                    probeResult.whenComplete((result, error) -> {
                        if (error != null) {
                            future.complete("Probe failed: " + error.getMessage());
                        } else if (result != null) {
                            future.complete(Objects.requireNonNullElse(getMessage(result), "Probe failed"));
                        } else {
                            future.complete(null);
                        }
                    });
                    futures[i] = future;
                } catch (Exception e) {
                    futures[i] = CompletableFuture.failedFuture(e);
                }
            }
            var resultFuture = CompletableFuture.allOf(futures).handle((r, error) -> {
                if (error != null) {
                    return HttpServerResponseException.of(error, 500, error.getMessage());
                }

                for (var future : futures) {
                    var result = future.getNow(null);
                    if (result != null) {
                        return HttpServerResponse.of(503, HttpBody.plaintext(String.valueOf(result)));
                    }
                }
                return HttpServerResponse.of(200, HttpBody.plaintext("OK"));
            });

            try {
                return resultFuture.get(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return HttpServerResponse.of(408, HttpBody.plaintext("Probe failed: timeout"));
            } catch (TimeoutException e) {
                return HttpServerResponse.of(408, HttpBody.plaintext("Probe failed: timeout"));
            } catch (ExecutionException e) {
                return HttpServerResponse.of(500, HttpBody.plaintext(Objects.requireNonNullElse(e.getMessage(), "")));
            }
        } finally {
            // close() would wait for a hanging probe, so interrupt it instead
            executor.shutdownNow();
        }
    }
}
