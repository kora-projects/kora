package main

import (
	"flag"
	"io"
	"log"
	"net/http"
)

// HTTP dependencies: the OTLP/HTTP collector and the REST API of the Zeebe gateway, which the Camunda client
// prefers over gRPC for some commands.

var otlpHTTPAddr = flag.String("otlp-http", "127.0.0.1:4318", "OTLP/HTTP collector address, empty to disable")
var zeebeRestAddr = flag.String("zeebe-rest", "127.0.0.1:8088", "Zeebe REST API address, empty to disable")

const zeebeVersion = "8.10.0"

func serveHTTP(name, addr string, handler http.Handler) {
	if addr == "" {
		return
	}
	go func() { log.Fatalf("%s: %v", name, http.ListenAndServe(addr, handler)) }()
	log.Printf("%s listening on %s", name, addr)
}

// otlpHTTP accepts every export: an empty body is a valid protobuf Export*ServiceResponse.
func otlpHTTP() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = io.Copy(io.Discard, r.Body)
		debugf("otlp-http: %s %s", r.Method, r.URL.Path)
		w.Header().Set("Content-Type", "application/x-protobuf")
		w.WriteHeader(http.StatusOK)
	})
}

func zeebeRest() http.Handler {
	mux := http.NewServeMux()
	json := func(body string) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			_, _ = io.Copy(io.Discard, r.Body)
			debugf("zeebe-rest: %s %s", r.Method, r.URL.Path)
			w.Header().Set("Content-Type", "application/json")
			_, _ = io.WriteString(w, body)
		}
	}
	mux.HandleFunc("GET /v2/topology", json(`{"brokers":[{"nodeId":0,"host":"127.0.0.1","port":26501,`+
		`"partitions":[{"partitionId":1,"role":"leader","health":"healthy"}],"version":"`+zeebeVersion+`"}],`+
		`"clusterSize":1,"partitionsCount":1,"replicationFactor":1,"gatewayVersion":"`+zeebeVersion+`"}`))
	mux.HandleFunc("POST /v2/deployments", json(`{"deploymentKey":"1","tenantId":"<default>","deployments":[]}`))
	mux.HandleFunc("POST /v2/jobs/activation", json(`{"jobs":[]}`))
	mux.HandleFunc("/", json(`{}`))
	return mux
}
