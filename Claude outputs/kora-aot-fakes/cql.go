package main

import (
	"bytes"
	"encoding/binary"
	"flag"
	"fmt"
	"io"
	"net"
	"regexp"
	"strings"
)

// The Cassandra fake speaks native protocol v4 as a single node Cassandra 3.11 cluster with no keyspaces:
// system.local returns this node, every other SELECT returns no rows, every other statement succeeds.

const (
	opError        = 0x00
	opStartup      = 0x01
	opReady        = 0x02
	opAuthenticate = 0x03
	opOptions      = 0x05
	opSupported    = 0x06
	opQuery        = 0x07
	opResult       = 0x08
	opPrepare      = 0x09
	opExecute      = 0x0A
	opRegister     = 0x0B
	opBatch        = 0x0D
	opAuthResponse = 0x0F
	opAuthSuccess  = 0x10

	errProtocol = 0x000A
	errInvalid  = 0x2200

	typeBoolean = 0x0004
	typeInt     = 0x0009
	typeUUID    = 0x000C
	typeVarchar = 0x000D
	typeInet    = 0x0010
	typeMap     = 0x0021
	typeSet     = 0x0022

	resultVoid        = 0x0001
	resultRows        = 0x0002
	resultSetKeyspace = 0x0003
	resultPrepared    = 0x0004
)

var cqlAuth = flag.Bool("cql-auth", true, "ask Cassandra clients for password authentication, accepting any credentials")

type cqlColumn struct {
	name  string
	typ   uint16
	value []byte // nil is null
}

type cqlFrame struct {
	version byte
	flags   byte
	stream  int16
	opcode  byte
	body    []byte
}

func readCqlFrame(r io.Reader) (*cqlFrame, error) {
	header := make([]byte, 9)
	if _, err := io.ReadFull(r, header); err != nil {
		return nil, err
	}
	f := &cqlFrame{version: header[0] & 0x7F, flags: header[1], stream: int16(binary.BigEndian.Uint16(header[2:4])), opcode: header[4]}
	length := binary.BigEndian.Uint32(header[5:9])
	f.body = make([]byte, length)
	if _, err := io.ReadFull(r, f.body); err != nil {
		return nil, err
	}
	return f, nil
}

func writeCqlFrame(w io.Writer, stream int16, opcode byte, body []byte) error {
	header := make([]byte, 9)
	header[0] = 0x84
	binary.BigEndian.PutUint16(header[2:4], uint16(stream))
	header[4] = opcode
	binary.BigEndian.PutUint32(header[5:9], uint32(len(body)))
	_, err := w.Write(append(header, body...))
	return err
}

type cqlBuf struct{ bytes.Buffer }

func (b *cqlBuf) short(v uint16) { _ = binary.Write(b, binary.BigEndian, v) }
func (b *cqlBuf) int(v int32)    { _ = binary.Write(b, binary.BigEndian, v) }
func (b *cqlBuf) string(s string) {
	b.short(uint16(len(s)))
	b.WriteString(s)
}
func (b *cqlBuf) bytes(v []byte) {
	if v == nil {
		b.int(-1)
		return
	}
	b.int(int32(len(v)))
	b.Write(v)
}
func (b *cqlBuf) shortBytes(v []byte) {
	b.short(uint16(len(v)))
	b.Write(v)
}

func handleCassandra(conn net.Conn) {
	prepared := map[string]string{}
	for {
		f, err := readCqlFrame(conn)
		if err != nil {
			if err != io.EOF {
				debugf("cql: read: %v", err)
			}
			return
		}
		if f.version != 3 && f.version != 4 {
			// the driver starts from the newest version and downgrades on this exact message
			debugf("cql: rejecting protocol version %d", f.version)
			body := cqlError(errProtocol, fmt.Sprintf("Invalid or unsupported protocol version (%d); supported versions are (3/v3, 4/v4)", f.version))
			_ = writeCqlFrame(conn, f.stream, opError, body)
			continue
		}
		opcode, body := answerCassandra(f, prepared)
		if err := writeCqlFrame(conn, f.stream, opcode, body); err != nil {
			return
		}
	}
}

func cqlError(code int32, message string) []byte {
	var b cqlBuf
	b.int(code)
	b.string(message)
	return b.Bytes()
}

func answerCassandra(f *cqlFrame, prepared map[string]string) (byte, []byte) {
	switch f.opcode {
	case opOptions:
		var b cqlBuf
		options := [][2]any{
			{"CQL_VERSION", []string{"3.4.4"}},
			{"COMPRESSION", []string{}},
			{"PROTOCOL_VERSIONS", []string{"3/v3", "4/v4"}},
		}
		b.short(uint16(len(options)))
		for _, o := range options {
			b.string(o[0].(string))
			values := o[1].([]string)
			b.short(uint16(len(values)))
			for _, v := range values {
				b.string(v)
			}
		}
		return opSupported, b.Bytes()
	case opStartup:
		if *cqlAuth {
			var b cqlBuf
			b.string("org.apache.cassandra.auth.PasswordAuthenticator")
			return opAuthenticate, b.Bytes()
		}
		return opReady, nil
	case opRegister:
		return opReady, nil
	case opAuthResponse:
		var b cqlBuf
		b.int(-1)
		return opAuthSuccess, b.Bytes()
	case opQuery:
		query := longString(f.body)
		debugf("cql: query %q", query)
		return opResult, cqlQueryResult(query)
	case opPrepare:
		query := longString(f.body)
		debugf("cql: prepare %q", query)
		id := []byte(fmt.Sprintf("%016x", len(prepared)+1))
		prepared[string(id)] = query
		return opResult, cqlPrepared(id, query)
	case opExecute:
		idLen := binary.BigEndian.Uint16(f.body[0:2])
		query := prepared[string(f.body[2:2+idLen])]
		debugf("cql: execute %q", query)
		return opResult, cqlQueryResult(query)
	case opBatch:
		return opResult, cqlVoid()
	}
	return opError, cqlError(errProtocol, fmt.Sprintf("unsupported opcode %d", f.opcode))
}

func longString(body []byte) string {
	n := binary.BigEndian.Uint32(body[0:4])
	return string(body[4 : 4+n])
}

func cqlVoid() []byte {
	var b cqlBuf
	b.int(resultVoid)
	return b.Bytes()
}

var cqlUse = regexp.MustCompile(`(?i)^\s*use\s+"?(\w+)"?`)
var cqlFrom = regexp.MustCompile(`(?i)\bfrom\s+"?(\w+)"?\s*\.\s*"?(\w+)"?`)

func cqlQueryResult(query string) []byte {
	if m := cqlUse.FindStringSubmatch(query); m != nil {
		learnKeyspace(m[1])
		var b cqlBuf
		b.int(resultSetKeyspace)
		b.string(m[1])
		return b.Bytes()
	}
	if !strings.HasPrefix(strings.ToUpper(strings.TrimSpace(query)), "SELECT") {
		return cqlVoid()
	}
	keyspace, table := "ks", "table"
	if m := cqlFrom.FindStringSubmatch(query); m != nil {
		keyspace, table = strings.ToLower(m[1]), strings.ToLower(m[2])
	}
	if keyspace == "system" && table == "local" {
		columns := localColumns()
		row := make([][]byte, len(columns))
		for i, c := range columns {
			row[i] = c.value
		}
		return cqlRows(keyspace, table, columns, [][][]byte{row})
	}
	if keyspace == "system_schema" && table == "keyspaces" {
		return cqlRows(keyspace, table, keyspaceColumns, keyspaceRows())
	}
	return cqlRows(keyspace, table, nil, nil)
}

func localColumns() []cqlColumn {
	inet := []byte{127, 0, 0, 1}
	hostID := []byte{0x6a, 0x0b, 0x52, 0x3b, 0x1e, 0x2f, 0x4c, 0x2d, 0x9a, 0x1b, 0x2b, 0x5e, 0x9f, 0x10, 0x00, 0x01}
	schemaVersion := []byte{0x6a, 0x0b, 0x52, 0x3b, 0x1e, 0x2f, 0x4c, 0x2d, 0x9a, 0x1b, 0x2b, 0x5e, 0x9f, 0x10, 0x00, 0x02}
	var tokens cqlBuf
	tokens.int(1)
	tokens.bytes([]byte("0"))
	text := func(name, value string) cqlColumn { return cqlColumn{name, typeVarchar, []byte(value)} }
	return []cqlColumn{
		text("key", "local"),
		text("bootstrapped", "COMPLETED"),
		{"broadcast_address", typeInet, inet},
		text("cluster_name", "kora-fakes"),
		text("cql_version", "3.4.4"),
		text("data_center", "datacenter1"),
		{"gossip_generation", typeInt, []byte{0, 0, 0, 1}},
		{"host_id", typeUUID, hostID},
		{"listen_address", typeInet, inet},
		text("native_protocol_version", "4"),
		text("partitioner", "org.apache.cassandra.dht.Murmur3Partitioner"),
		text("rack", "rack1"),
		text("release_version", "4.1.10"),
		{"rpc_address", typeInet, inet},
		{"rpc_port", typeInt, []byte{0, 0, 0x23, 0x52}},
		{"schema_version", typeUUID, schemaVersion},
		{"tokens", typeSet, tokens.Bytes()},
	}
}

func writeColumnSpecs(b *cqlBuf, keyspace, table string, columns []cqlColumn) {
	b.int(0x0001) // global tables spec
	b.int(int32(len(columns)))
	b.string(keyspace)
	b.string(table)
	for _, c := range columns {
		b.string(c.name)
		b.short(c.typ)
		switch c.typ {
		case typeSet:
			b.short(typeVarchar)
		case typeMap:
			b.short(typeVarchar)
			b.short(typeVarchar)
		}
	}
}

func cqlRows(keyspace, table string, columns []cqlColumn, rows [][][]byte) []byte {
	var b cqlBuf
	b.int(resultRows)
	writeColumnSpecs(&b, keyspace, table, columns)
	b.int(int32(len(rows)))
	for _, row := range rows {
		for _, v := range row {
			b.bytes(v)
		}
	}
	return b.Bytes()
}

var cqlMarker = regexp.MustCompile(`\?|:\w+`)

// A prepared statement declares one varchar bind marker per ? and no result columns, so EXECUTE returns no rows.
func cqlPrepared(id []byte, query string) []byte {
	var b cqlBuf
	b.int(resultPrepared)
	b.shortBytes(id)
	markers := len(cqlMarker.FindAllString(query, -1))
	b.int(0x0001)
	b.int(int32(markers))
	b.int(0) // partition key count
	b.string("ks")
	b.string("table")
	for i := 0; i < markers; i++ {
		b.string(fmt.Sprintf("p%d", i))
		b.short(typeVarchar)
	}
	b.int(0x0004) // result metadata: no metadata
	b.int(0)
	return b.Bytes()
}
