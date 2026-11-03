package main

import (
	"flag"
	"log"
	"net"
	"strings"

	"google.golang.org/grpc"
	"google.golang.org/protobuf/encoding/protowire"
)

// One gRPC server for every gRPC dependency: the Zeebe gateway, the OTLP collector and any service a grpc-client
// calls. It knows no proto files: a unary call gets an empty message, which is a valid default of any response type,
// long polling methods stay open until the client cancels them, and the few answers init depends on are encoded by hand.

var grpcAddrs = flag.String("grpc", "127.0.0.1:26500,127.0.0.1:4317,127.0.0.1:50051", "comma separated addresses of the gRPC fake, empty to disable")

type rawCodec struct{}

func (rawCodec) Marshal(v any) ([]byte, error) { return *(v.(*[]byte)), nil }
func (rawCodec) Unmarshal(data []byte, v any) error {
	*(v.(*[]byte)) = append([]byte(nil), data...)
	return nil
}
func (rawCodec) Name() string { return "proto" }

func serveGrpc() {
	for _, addr := range strings.Split(*grpcAddrs, ",") {
		if addr = strings.TrimSpace(addr); addr == "" {
			continue
		}
		listener, err := net.Listen("tcp", addr)
		if err != nil {
			log.Fatalf("grpc: %v", err)
		}
		//nolint:staticcheck // a raw codec has to replace the proto codec for every service
		server := grpc.NewServer(grpc.UnknownServiceHandler(handleGrpc), grpc.ForceServerCodec(rawCodec{}))
		go func() { log.Fatalf("grpc: %v", server.Serve(listener)) }()
		log.Printf("grpc listening on %s", addr)
	}
}

func handleGrpc(_ any, stream grpc.ServerStream) error {
	method, _ := grpc.MethodFromServerStream(stream)
	var request []byte
	_ = stream.RecvMsg(&request)
	debugf("grpc: %s", method)
	switch method {
	case "/gateway_protocol.Gateway/ActivateJobs", "/gateway_protocol.Gateway/StreamActivatedJobs":
		// no jobs: a long poll ends when the client gives up on it
		<-stream.Context().Done()
		return nil
	case "/gateway_protocol.Gateway/Topology":
		response := zeebeTopology()
		return stream.SendMsg(&response)
	case "/gateway_protocol.Gateway/DeployResource":
		response := zeebeDeployment()
		return stream.SendMsg(&response)
	}
	response := []byte{}
	return stream.SendMsg(&response)
}

// TopologyResponse of gateway.proto: a single healthy broker leading the single partition.
func zeebeTopology() []byte {
	var partition []byte
	partition = protowire.AppendTag(partition, 1, protowire.VarintType)
	partition = protowire.AppendVarint(partition, 1)

	var broker []byte
	broker = protowire.AppendTag(broker, 2, protowire.BytesType)
	broker = protowire.AppendString(broker, "127.0.0.1")
	broker = protowire.AppendTag(broker, 3, protowire.VarintType)
	broker = protowire.AppendVarint(broker, 26501)
	broker = protowire.AppendTag(broker, 4, protowire.BytesType)
	broker = protowire.AppendBytes(broker, partition)
	broker = protowire.AppendTag(broker, 5, protowire.BytesType)
	broker = protowire.AppendString(broker, zeebeVersion)

	var topology []byte
	topology = protowire.AppendTag(topology, 1, protowire.BytesType)
	topology = protowire.AppendBytes(topology, broker)
	for field := protowire.Number(2); field <= 4; field++ {
		topology = protowire.AppendTag(topology, field, protowire.VarintType)
		topology = protowire.AppendVarint(topology, 1)
	}
	topology = protowire.AppendTag(topology, 5, protowire.BytesType)
	topology = protowire.AppendString(topology, zeebeVersion)
	return topology
}

// DeployResourceResponse of gateway.proto: accepted, with no deployed resources described.
func zeebeDeployment() []byte {
	var deployment []byte
	deployment = protowire.AppendTag(deployment, 1, protowire.VarintType)
	deployment = protowire.AppendVarint(deployment, 1)
	deployment = protowire.AppendTag(deployment, 3, protowire.BytesType)
	deployment = protowire.AppendString(deployment, "<default>")
	return deployment
}
