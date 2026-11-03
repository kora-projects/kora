package main

import (
	"log"
	"net"
)

func serve(name, addr string, handle func(net.Conn)) {
	listener, err := net.Listen("tcp", addr)
	if err != nil {
		log.Fatalf("%s: %v", name, err)
	}
	log.Printf("%s listening on %s", name, addr)
	for {
		conn, err := listener.Accept()
		if err != nil {
			log.Printf("%s: accept: %v", name, err)
			continue
		}
		go func() {
			defer conn.Close()
			handle(conn)
		}()
	}
}

func debugf(format string, args ...any) {
	if *verbose {
		log.Printf(format, args...)
	}
}
