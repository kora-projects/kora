// kora-fakes starts fake servers for the external dependencies of a Kora application on their default ports,
// so an AOT cache training run can pass graph init without real infrastructure.
package main

import (
	"flag"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"

	"github.com/alicebob/miniredis/v2"
	"github.com/johannesboyne/gofakes3"
	"github.com/johannesboyne/gofakes3/backend/s3mem"
	"github.com/twmb/franz-go/pkg/kfake"
)

var verbose = flag.Bool("v", false, "log every query received by the Postgres and Cassandra fakes")

func main() {
	pgAddr := flag.String("pg", "127.0.0.1:5432", "Postgres address, empty to disable")
	cqlAddr := flag.String("cql", "127.0.0.1:9042", "Cassandra address, empty to disable")
	redisAddr := flag.String("redis", "127.0.0.1:6379", "Redis address, empty to disable")
	s3Addr := flag.String("s3", "127.0.0.1:9000", "S3 address, empty to disable")
	kafkaPort := flag.Int("kafka", 9092, "Kafka port, 0 to disable")
	flag.Parse()

	if *pgAddr != "" {
		loadPgState()
		go serve("postgres", *pgAddr, handlePostgres)
	}
	if *cqlAddr != "" {
		go serve("cassandra", *cqlAddr, handleCassandra)
	}
	if *redisAddr != "" {
		redis := miniredis.NewMiniRedis()
		if err := redis.StartAddr(*redisAddr); err != nil {
			log.Fatalf("redis: %v", err)
		}
		log.Printf("redis listening on %s", *redisAddr)
	}
	if *s3Addr != "" {
		backend := s3mem.New()
		_ = backend.CreateBucket("bucket")
		server := gofakes3.New(backend, gofakes3.WithAutoBucket(true))
		go func() {
			log.Fatalf("s3: %v", http.ListenAndServe(*s3Addr, server.Server()))
		}()
		log.Printf("s3 listening on %s", *s3Addr)
	}
	if *kafkaPort != 0 {
		cluster, err := kfake.NewCluster(kfake.Ports(*kafkaPort), kfake.AllowAutoTopicCreation(), kfake.DefaultNumPartitions(1))
		if err != nil {
			log.Fatalf("kafka: %v", err)
		}
		defer cluster.Close()
		log.Printf("kafka listening on %v", cluster.ListenAddrs())
	}
	serveGrpc()
	serveHTTP("otlp-http", *otlpHTTPAddr, otlpHTTP())
	serveHTTP("zeebe-rest", *zeebeRestAddr, zeebeRest())

	log.Printf("kora-fakes ready")
	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop
	savePgState()
}
