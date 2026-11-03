package main

import (
	"fmt"
	"io"
	"log"
	"net"
	"regexp"
	"strconv"
	"strings"

	"github.com/jackc/pgx/v5/pgproto3"
)

// The Postgres fake behaves like an empty database: every statement succeeds, SELECT without FROM and
// COUNT(*) return one row, any other SELECT returns no rows. All columns are text, so text and binary
// result formats carry the same bytes.

const textOID = 25

// pgNull marks a NULL value in a result row.
const pgNull = "\x00"

type pgResult struct {
	columns []string
	rows    [][]string
	tag     string
	empty   bool
}

type pgStatement struct {
	sql       string
	paramOIDs []uint32
}

func handlePostgres(conn net.Conn) {
	backend := pgproto3.NewBackend(conn, conn)
	if !pgStartup(conn, backend) {
		return
	}
	statements := map[string]pgStatement{}
	portals := map[string]pgPortal{}
	txStatus := byte('I')
	failed := false
	for {
		msg, err := backend.Receive()
		if err != nil {
			if err != io.EOF {
				debugf("pg: receive: %v", err)
			}
			return
		}
		// after an error in the extended protocol everything up to Sync is skipped
		if _, isSync := msg.(*pgproto3.Sync); failed && !isSync {
			continue
		}
		switch m := msg.(type) {
		case *pgproto3.Query:
			debugf("pg: query %q", m.String)
			queryFailed := false
			for _, sql := range splitStatements(m.String) {
				if relation, unknown := unknownRelation(sql); unknown {
					sendPgError(backend, "42P01", fmt.Sprintf("relation %q does not exist", relation))
					if txStatus == 'T' {
						txStatus = 'E'
					}
					queryFailed = true
					break
				}
				res := answerPostgres(sql, nil)
				if applied := applyPostgres(sql, nil); applied != nil {
					res = *applied
				}
				txStatus = nextTxStatus(sql, txStatus)
				if res.empty {
					backend.Send(&pgproto3.EmptyQueryResponse{})
					continue
				}
				if len(res.columns) > 0 {
					backend.Send(rowDescription(res.columns))
				}
				sendRows(backend, res)
			}
			if strings.TrimSpace(m.String) == "" && !queryFailed {
				backend.Send(&pgproto3.EmptyQueryResponse{})
			}
			backend.Send(&pgproto3.ReadyForQuery{TxStatus: txStatus})
			if err := backend.Flush(); err != nil {
				return
			}
		case *pgproto3.Parse:
			debugf("pg: parse %q", m.Query)
			if relation, unknown := unknownRelation(m.Query); unknown {
				sendPgError(backend, "42P01", fmt.Sprintf("relation %q does not exist", relation))
				if txStatus == 'T' {
					txStatus = 'E'
				}
				failed = true
				continue
			}
			statements[m.Name] = pgStatement{sql: m.Query, paramOIDs: m.ParameterOIDs}
			backend.Send(&pgproto3.ParseComplete{})
		case *pgproto3.Bind:
			stmt := statements[m.PreparedStatement]
			portals[m.DestinationPortal] = pgPortal{sql: stmt.sql, params: decodeParams(m, paramOIDs(stmt))}
			backend.Send(&pgproto3.BindComplete{})
		case *pgproto3.Describe:
			var portal pgPortal
			if m.ObjectType == 'S' {
				stmt := statements[m.Name]
				portal.sql = stmt.sql
				backend.Send(&pgproto3.ParameterDescription{ParameterOIDs: paramOIDs(stmt)})
			} else {
				portal = portals[m.Name]
			}
			res := answerPostgres(portal.sql, portal.params)
			if len(res.columns) > 0 {
				backend.Send(rowDescription(res.columns))
			} else {
				backend.Send(&pgproto3.NoData{})
			}
		case *pgproto3.Execute:
			portal := portals[m.Portal]
			debugf("pg: execute %q %q", firstLine(portal.sql), portal.params)
			res := answerPostgres(portal.sql, portal.params)
			if applied := applyPostgres(portal.sql, portal.params); applied != nil {
				res = *applied
			}
			txStatus = nextTxStatus(portal.sql, txStatus)
			if res.empty {
				backend.Send(&pgproto3.EmptyQueryResponse{})
			} else {
				sendRows(backend, res)
			}
		case *pgproto3.Close:
			if m.ObjectType == 'S' {
				delete(statements, m.Name)
			} else {
				delete(portals, m.Name)
			}
			backend.Send(&pgproto3.CloseComplete{})
		case *pgproto3.Sync:
			failed = false
			backend.Send(&pgproto3.ReadyForQuery{TxStatus: txStatus})
			if err := backend.Flush(); err != nil {
				return
			}
		case *pgproto3.Flush:
			if err := backend.Flush(); err != nil {
				return
			}
		case *pgproto3.Terminate:
			return
		default:
			debugf("pg: unsupported message %T", msg)
		}
	}
}

func pgStartup(conn net.Conn, backend *pgproto3.Backend) bool {
	for {
		msg, err := backend.ReceiveStartupMessage()
		if err != nil {
			debugf("pg: startup: %v", err)
			return false
		}
		switch m := msg.(type) {
		case *pgproto3.SSLRequest, *pgproto3.GSSEncRequest:
			if _, err := conn.Write([]byte{'N'}); err != nil {
				return false
			}
		case *pgproto3.StartupMessage:
			user := m.Parameters["user"]
			debugf("pg: startup user=%s database=%s", user, m.Parameters["database"])
			if *pgPassword != "" {
				if err := pgScram(backend); err != nil {
					log.Printf("pg: scram: %v", err)
					return false
				}
			}
			backend.Send(&pgproto3.AuthenticationOk{})
			for _, p := range [][2]string{
				{"server_version", "17.0"},
				{"server_encoding", "UTF8"},
				{"client_encoding", "UTF8"},
				{"DateStyle", "ISO, MDY"},
				{"IntervalStyle", "postgres"},
				{"TimeZone", "UTC"},
				{"integer_datetimes", "on"},
				{"standard_conforming_strings", "on"},
				{"is_superuser", "on"},
				{"session_authorization", user},
				{"application_name", m.Parameters["application_name"]},
			} {
				backend.Send(&pgproto3.ParameterStatus{Name: p[0], Value: p[1]})
			}
			backend.Send(&pgproto3.BackendKeyData{ProcessID: 1, SecretKey: []byte{0, 0, 0, 1}})
			backend.Send(&pgproto3.ReadyForQuery{TxStatus: 'I'})
			return backend.Flush() == nil
		case *pgproto3.CancelRequest:
			return false
		default:
			log.Printf("pg: unexpected startup message %T", msg)
			return false
		}
	}
}

func rowDescription(columns []string) *pgproto3.RowDescription {
	fields := make([]pgproto3.FieldDescription, len(columns))
	for i, c := range columns {
		fields[i] = pgproto3.FieldDescription{Name: []byte(c), DataTypeOID: textOID, DataTypeSize: -1, TypeModifier: -1}
	}
	return &pgproto3.RowDescription{Fields: fields}
}

func sendRows(backend *pgproto3.Backend, res pgResult) {
	for _, row := range res.rows {
		values := make([][]byte, len(row))
		for i, v := range row {
			if v != pgNull {
				values[i] = []byte(v)
			}
		}
		backend.Send(&pgproto3.DataRow{Values: values})
	}
	backend.Send(&pgproto3.CommandComplete{CommandTag: []byte(res.tag)})
}

var paramRef = regexp.MustCompile(`\$(\d+)`)

// Parse may leave parameter types unspecified, the description has to name one type per $n.
func paramOIDs(stmt pgStatement) []uint32 {
	count := len(stmt.paramOIDs)
	for _, m := range paramRef.FindAllStringSubmatch(stmt.sql, -1) {
		if n, _ := strconv.Atoi(m[1]); n > count {
			count = n
		}
	}
	oids := make([]uint32, count)
	for i := range oids {
		if i < len(stmt.paramOIDs) && stmt.paramOIDs[i] != 0 {
			oids[i] = stmt.paramOIDs[i]
		} else {
			oids[i] = textOID
		}
	}
	return oids
}

func nextTxStatus(sql string, current byte) byte {
	switch firstWord(sql) {
	case "BEGIN", "START":
		return 'T'
	case "COMMIT", "ROLLBACK", "END", "ABORT":
		return 'I'
	}
	return current
}

func firstWord(sql string) string {
	sql = stripComments(sql)
	fields := strings.Fields(sql)
	if len(fields) == 0 {
		return ""
	}
	return strings.ToUpper(strings.TrimRight(fields[0], ";("))
}

var lineComment = regexp.MustCompile(`(?m)--.*$`)
var blockComment = regexp.MustCompile(`(?s)/\*.*?\*/`)

func stripComments(sql string) string {
	return strings.TrimSpace(blockComment.ReplaceAllString(lineComment.ReplaceAllString(sql, ""), ""))
}

// splitStatements splits a simple query on top level semicolons, outside quotes and dollar quoted bodies.
func splitStatements(sql string) []string {
	var result []string
	var current strings.Builder
	inSingle, inDouble := false, false
	dollarTag := ""
	for i := 0; i < len(sql); i++ {
		c := sql[i]
		switch {
		case dollarTag != "":
			if strings.HasPrefix(sql[i:], dollarTag) {
				current.WriteString(dollarTag)
				i += len(dollarTag) - 1
				dollarTag = ""
				continue
			}
		case inSingle:
			if c == '\'' {
				inSingle = false
			}
		case inDouble:
			if c == '"' {
				inDouble = false
			}
		case c == '\'':
			inSingle = true
		case c == '"':
			inDouble = true
		case c == '$':
			if end := strings.IndexByte(sql[i+1:], '$'); end >= 0 && isTag(sql[i+1:i+1+end]) {
				dollarTag = sql[i : i+end+2]
				current.WriteString(dollarTag)
				i += end + 1
				continue
			}
		case c == ';':
			if s := strings.TrimSpace(current.String()); s != "" {
				result = append(result, s)
			}
			current.Reset()
			continue
		}
		current.WriteByte(c)
	}
	if s := strings.TrimSpace(current.String()); s != "" {
		result = append(result, s)
	}
	return result
}

func isTag(s string) bool {
	for _, r := range s {
		if !(r == '_' || r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9') {
			return false
		}
	}
	return true
}

func answerPostgres(sql string, params []string) pgResult {
	clean := stripComments(sql)
	if clean == "" {
		return pgResult{empty: true}
	}
	word := firstWord(clean)
	switch word {
	case "SELECT", "WITH", "VALUES":
		return answerSelect(clean, params)
	case "SHOW":
		name := strings.ToLower(strings.Trim(strings.Join(strings.Fields(clean)[1:], "_"), ";"))
		return pgResult{columns: []string{name}, rows: [][]string{{showValue(name)}}, tag: "SHOW"}
	case "INSERT":
		return pgResult{tag: "INSERT 0 1"}
	case "UPDATE":
		// lock tables of migration tools are taken by an UPDATE that has to change exactly one row
		return pgResult{tag: "UPDATE 1"}
	case "DELETE", "MERGE":
		return pgResult{tag: word + " 0"}
	case "BEGIN", "START":
		return pgResult{tag: "BEGIN"}
	case "END":
		return pgResult{tag: "COMMIT"}
	case "CREATE", "DROP", "ALTER":
		fields := strings.Fields(strings.ToUpper(clean))
		object := fields[1]
		if object == "UNIQUE" || object == "OR" {
			object = fields[len(fields)-1]
		}
		return pgResult{tag: word + " " + object}
	}
	return pgResult{tag: word}
}

func showValue(name string) string {
	switch name {
	case "transaction_isolation_level", "transaction_isolation":
		return "read committed"
	case "search_path":
		return `"$user", public`
	case "server_version":
		return "17.0"
	case "server_version_num":
		return "170000"
	case "timezone":
		return "UTC"
	case "standard_conforming_strings":
		return "on"
	case "max_identifier_length":
		return "63"
	}
	return ""
}

func answerSelect(sql string, params []string) pgResult {
	items, from, hasFrom := selectList(sql)
	columns := make([]string, len(items))
	values := make([]string, len(items))
	aggregate := false
	for i, item := range items {
		columns[i] = columnName(item, i)
		values[i] = scalarValue(item)
		if strings.Contains(strings.ToLower(item), "exists") {
			values[i] = boolValue(tableExists(sql, params))
		}
		if value, ok := aggregateValue(item); ok {
			aggregate = true
			values[i] = value
		}
	}
	if hasFrom {
		if stored, ok := selectStored(from, items, columns, params); ok {
			return stored
		}
	}
	if hasFrom && !aggregate {
		return pgResult{columns: columns, tag: "SELECT 0"}
	}
	return pgResult{columns: columns, rows: [][]string{values}, tag: "SELECT 1"}
}

var selectStart = regexp.MustCompile(`(?is)^(?:with\b.*?\)\s*)?select\s+(?:distinct\s+(?:on\s*\([^)]*\)\s*)?)?`)

// selectList returns the top level items of the outermost SELECT and whether it has a FROM clause.
func selectList(sql string) ([]string, string, bool) {
	loc := selectStart.FindStringIndex(sql)
	if loc == nil {
		return []string{"?column?"}, "", true
	}
	rest := sql[loc[1]:]
	var items []string
	depth := 0
	inSingle, inDouble := false, false
	start := 0
	upper := strings.ToUpper(rest)
	for i := 0; i < len(rest); i++ {
		c := rest[i]
		switch {
		case inSingle:
			if c == '\'' {
				inSingle = false
			}
			continue
		case inDouble:
			if c == '"' {
				inDouble = false
			}
			continue
		case c == '\'':
			inSingle = true
		case c == '"':
			inDouble = true
		case c == '(':
			depth++
		case c == ')':
			depth--
		case c == ',' && depth == 0:
			items = append(items, strings.TrimSpace(rest[start:i]))
			start = i + 1
		case depth == 0 && isKeywordAt(upper, i, "FROM"):
			items = append(items, strings.TrimSpace(rest[start:i]))
			return items, rest[i:], true
		case depth == 0 && (isKeywordAt(upper, i, "WHERE") || isKeywordAt(upper, i, "UNION") || isKeywordAt(upper, i, "LIMIT") || isKeywordAt(upper, i, "ORDER")):
			items = append(items, strings.TrimSpace(rest[start:i]))
			return items, "", false
		}
	}
	items = append(items, strings.TrimSpace(strings.TrimRight(rest[start:], "; \n\t")))
	return items, "", false
}

var fromRelation = regexp.MustCompile(`(?is)^from\s+(?:"?(\w+)"?\.)?"?(\w+)"?\s*(\()?`)

// unknownRelation finds a SELECT from a table that was never created: an empty database fails it, and tools such as
// Liquibase rely on that error to find out a table does not exist yet.
func unknownRelation(sql string) (string, bool) {
	clean := stripComments(sql)
	if firstWord(clean) != "SELECT" {
		return "", false
	}
	_, from, hasFrom := selectList(clean)
	if !hasFrom {
		return "", false
	}
	m := fromRelation.FindStringSubmatch(from)
	if m == nil || m[3] != "" {
		// a subquery or a set returning function
		return "", false
	}
	schema, name := strings.ToLower(m[1]), strings.ToLower(m[2])
	if schema == "pg_catalog" || schema == "information_schema" || strings.HasPrefix(name, "pg_") || name == "dual" {
		return "", false
	}
	pgStore.Lock()
	defer pgStore.Unlock()
	if _, ok := pgStore.tables[name]; ok {
		return "", false
	}
	return name, true
}

func sendPgError(backend *pgproto3.Backend, code, message string) {
	debugf("pg: error %s %s", code, message)
	backend.Send(&pgproto3.ErrorResponse{Severity: "ERROR", SeverityUnlocalized: "ERROR", Code: code, Message: message})
}

func isKeywordAt(upper string, i int, keyword string) bool {
	if !strings.HasPrefix(upper[i:], keyword) {
		return false
	}
	before := i == 0 || !isIdentChar(upper[i-1])
	after := i+len(keyword) >= len(upper) || !isIdentChar(upper[i+len(keyword)])
	return before && after
}

func isIdentChar(c byte) bool {
	return c == '_' || c == '.' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
}

var aliasPattern = regexp.MustCompile(`(?is)\bas\s+("?)([\w$]+)"?\s*$`)
var identPattern = regexp.MustCompile(`(?s)^"?([\w$]+)"?(?:\."?([\w$]+)"?)?$`)
var funcPattern = regexp.MustCompile(`(?s)^(?:\w+\.)?(\w+)\s*\(`)

func columnName(item string, index int) string {
	if m := aliasPattern.FindStringSubmatch(item); m != nil {
		if m[1] == "" {
			return strings.ToLower(m[2])
		}
		return m[2]
	}
	if m := identPattern.FindStringSubmatch(item); m != nil {
		if m[2] != "" {
			return m[2]
		}
		return m[1]
	}
	if m := funcPattern.FindStringSubmatch(item); m != nil {
		return strings.ToLower(m[1])
	}
	return "?column?"
}

var aggregateCall = regexp.MustCompile(`(?i)\b(count|max|min|sum|avg|bool_and|bool_or)\s*\(`)

// aggregateValue is the value of an aggregate over an empty table: zero for COUNT, NULL for the others.
func aggregateValue(item string) (string, bool) {
	m := aggregateCall.FindStringSubmatch(item)
	if m == nil {
		return "", false
	}
	lower := strings.ToLower(strings.TrimSpace(item))
	switch {
	case strings.EqualFold(m[1], "count"):
		return "0", true
	case strings.HasPrefix(lower, "coalesce("):
		return "0", true
	}
	return pgNull, true
}

var numberLiteral = regexp.MustCompile(`^-?\d+(\.\d+)?$`)
var stringLiteral = regexp.MustCompile(`(?s)^'(.*)'(?:::\w+)?$`)

func scalarValue(item string) string {
	expr := strings.TrimSpace(aliasPattern.ReplaceAllString(item, ""))
	lower := strings.ToLower(expr)
	switch {
	case numberLiteral.MatchString(expr):
		return expr
	case stringLiteral.MatchString(expr):
		return stringLiteral.FindStringSubmatch(expr)[1]
	case strings.Contains(lower, "version()"):
		return "PostgreSQL 17.0 on x86_64-pc-linux-gnu, compiled by gcc, 64-bit"
	case strings.Contains(lower, "current_user"), strings.Contains(lower, "session_user"), strings.Contains(lower, "user"):
		return "postgres"
	case strings.Contains(lower, "current_database"):
		return "postgres"
	case strings.Contains(lower, "current_schema"):
		return "public"
	case strings.Contains(lower, "lock"):
		return "t"
	case strings.Contains(lower, "exists"):
		return "f"
	case strings.HasPrefix(lower, "now()"), strings.Contains(lower, "current_timestamp"):
		return "2026-01-01 00:00:00+00"
	case strings.HasPrefix(lower, "null"):
		return pgNull
	}
	return "1"
}
