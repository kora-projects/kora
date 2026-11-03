package main

import (
	"flag"
	"sort"
	"strings"
	"sync"
)

// Schema metadata of the Cassandra fake: the system keyspace and the application keyspaces, from -cql-keyspaces
// and from USE statements, so the driver builds its token map and replication strategies as against a real cluster.

var cqlKeyspaces = flag.String("cql-keyspaces", "", "comma separated keyspaces reported by the Cassandra fake besides the ones it sees in USE")

var learnedKeyspaces = struct {
	sync.Mutex
	names map[string]bool
}{names: map[string]bool{}}

func learnKeyspace(name string) {
	learnedKeyspaces.Lock()
	learnedKeyspaces.names[strings.ToLower(name)] = true
	learnedKeyspaces.Unlock()
}

var keyspaceColumns = []cqlColumn{
	{name: "keyspace_name", typ: typeVarchar},
	{name: "durable_writes", typ: typeBoolean},
	{name: "replication", typ: typeMap},
}

func keyspaceRows() [][][]byte {
	names := map[string]bool{}
	for _, name := range strings.Split(*cqlKeyspaces, ",") {
		if name = strings.TrimSpace(name); name != "" {
			names[strings.ToLower(name)] = true
		}
	}
	learnedKeyspaces.Lock()
	for name := range learnedKeyspaces.names {
		names[name] = true
	}
	learnedKeyspaces.Unlock()
	sorted := make([]string, 0, len(names))
	for name := range names {
		sorted = append(sorted, name)
	}
	sort.Strings(sorted)

	rows := [][][]byte{keyspaceRow("system", map[string]string{"class": "org.apache.cassandra.locator.LocalStrategy"})}
	for _, name := range sorted {
		rows = append(rows, keyspaceRow(name, map[string]string{"class": "org.apache.cassandra.locator.SimpleStrategy", "replication_factor": "1"}))
	}
	return rows
}

func keyspaceRow(name string, replication map[string]string) [][]byte {
	keys := make([]string, 0, len(replication))
	for k := range replication {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var m cqlBuf
	m.int(int32(len(keys)))
	for _, k := range keys {
		m.bytes([]byte(k))
		m.bytes([]byte(replication[k]))
	}
	return [][]byte{[]byte(name), {1}, m.Bytes()}
}
