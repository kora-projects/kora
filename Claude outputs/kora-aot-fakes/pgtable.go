package main

import (
	"encoding/json"
	"flag"
	"log"
	"os"
	"regexp"
	"strconv"
	"strings"
	"sync"
)

// Rows of the tables created through the Postgres fake. Only single table statements are understood: INSERT ... VALUES,
// and SELECT, UPDATE and DELETE filtered by "column = value" conditions joined with AND, any other condition is
// ignored. That is enough for the metadata tables of migration tools, schedulers and process engines, which insert
// a row and read it back by key. With -pg-state the rows outlive the process, so a second run sees a migrated database.

var pgStateFile = flag.String("pg-state", "", "file the Postgres fake loads its tables from and saves them to on exit")

type pgTable struct {
	Columns []string            `json:"columns"`
	Rows    []map[string]string `json:"rows"`
}

var pgStore = struct {
	sync.Mutex
	tables map[string]*pgTable
}{tables: map[string]*pgTable{}}

func loadPgState() {
	if *pgStateFile == "" {
		return
	}
	data, err := os.ReadFile(*pgStateFile)
	if err != nil {
		if !os.IsNotExist(err) {
			log.Printf("pg: state: %v", err)
		}
		return
	}
	pgStore.Lock()
	defer pgStore.Unlock()
	if err := json.Unmarshal(data, &pgStore.tables); err != nil {
		log.Printf("pg: state: %v", err)
	}
	log.Printf("pg: loaded %d tables from %s", len(pgStore.tables), *pgStateFile)
}

func savePgState() {
	if *pgStateFile == "" {
		return
	}
	pgStore.Lock()
	defer pgStore.Unlock()
	data, err := json.Marshal(pgStore.tables)
	if err == nil {
		err = os.WriteFile(*pgStateFile, data, 0o644)
	}
	if err != nil {
		log.Printf("pg: state: %v", err)
	}
}

var createTableColumns = regexp.MustCompile(`(?is)^\s*create\s+(?:(?:global\s+|local\s+)?(?:temporary|temp|unlogged)\s+)?table\s+(?:if\s+not\s+exists\s+)?(?:"?\w+"?\.)?"?(\w+)"?\s*\((.*)\)`)
var insertInto = regexp.MustCompile(`(?is)^\s*insert\s+into\s+(?:"?\w+"?\.)?"?(\w+)"?\s*\(([^)]*)\)\s*values\s*(.*?)\s*(?:returning\b.*)?;?\s*$`)
var updateTable = regexp.MustCompile(`(?is)^\s*update\s+(?:"?\w+"?\.)?"?(\w+)"?(?:\s+(?:as\s+)?\w+)?\s+set\s+(.*?)(?:\s+where\s+(.*?))?\s*;?\s*$`)
var deleteFrom = regexp.MustCompile(`(?is)^\s*delete\s+from\s+(?:"?\w+"?\.)?"?(\w+)"?(?:\s+(?:as\s+)?\w+)?(?:\s+where\s+(.*?))?\s*;?\s*$`)
var columnDefinitionSkip = regexp.MustCompile(`(?i)^(constraint|primary|unique|foreign|check|exclude|like)\b`)

// applyPostgres runs the effect of a statement on the store, a DML statement on a stored table gets its real row count.
func applyPostgres(sql string, params []string) *pgResult {
	clean := stripComments(sql)
	if m := createTableColumns.FindStringSubmatch(clean); m != nil {
		var columns []string
		for _, definition := range splitTopLevel(m[2], ',') {
			definition = strings.TrimSpace(definition)
			if definition == "" || columnDefinitionSkip.MatchString(definition) {
				continue
			}
			columns = append(columns, unquote(strings.Fields(definition)[0]))
		}
		pgStore.Lock()
		if _, exists := pgStore.tables[strings.ToLower(m[1])]; !exists {
			pgStore.tables[strings.ToLower(m[1])] = &pgTable{Columns: columns}
		}
		pgStore.Unlock()
		return nil
	}
	if m := insertInto.FindStringSubmatch(clean); m != nil {
		pgStore.Lock()
		defer pgStore.Unlock()
		table := pgStore.tables[strings.ToLower(m[1])]
		if table == nil {
			return nil
		}
		columns := splitTopLevel(m[2], ',')
		inserted := 0
		for _, tuple := range splitTopLevel(m[3], ',') {
			tuple = strings.TrimSpace(tuple)
			if !strings.HasPrefix(tuple, "(") || !strings.HasSuffix(tuple, ")") {
				continue
			}
			values := splitTopLevel(tuple[1:len(tuple)-1], ',')
			row := map[string]string{}
			for i, column := range columns {
				if i < len(values) {
					row[unquote(column)] = sqlValue(values[i], params)
				}
			}
			table.Rows = append(table.Rows, row)
			inserted++
		}
		return &pgResult{tag: "INSERT 0 " + strconv.Itoa(inserted)}
	}
	if m := updateTable.FindStringSubmatch(clean); m != nil {
		pgStore.Lock()
		defer pgStore.Unlock()
		table := pgStore.tables[strings.ToLower(m[1])]
		if table == nil {
			return nil
		}
		updated := 0
		for _, row := range table.Rows {
			if matches(row, m[3], params) {
				for _, assignment := range splitTopLevel(m[2], ',') {
					if column, value, ok := strings.Cut(assignment, "="); ok {
						row[unquote(column)] = sqlValue(value, params)
					}
				}
				updated++
			}
		}
		return &pgResult{tag: "UPDATE " + strconv.Itoa(updated)}
	}
	if m := deleteFrom.FindStringSubmatch(clean); m != nil {
		pgStore.Lock()
		defer pgStore.Unlock()
		table := pgStore.tables[strings.ToLower(m[1])]
		if table == nil {
			return nil
		}
		kept := table.Rows[:0]
		for _, row := range table.Rows {
			if !matches(row, m[2], params) {
				kept = append(kept, row)
			}
		}
		deleted := len(table.Rows) - len(kept)
		table.Rows = kept
		return &pgResult{tag: "DELETE " + strconv.Itoa(deleted)}
	}
	return nil
}

var selectFromTable = regexp.MustCompile(`(?is)\bfrom\s+(?:"?\w+"?\.)?"?(\w+)"?(?:\s+(?:as\s+)?(\w+))?\s*(.*)$`)
var whereClause = regexp.MustCompile(`(?is)^where\s+(.*?)(?:\s+(?:order\s+by|group\s+by|limit|offset|for\s+update|for\s+share)\b.*)?;?\s*$`)

// selectStored answers a SELECT from one stored table, false when the statement reads anything else.
func selectStored(sql string, items []string, columns []string, params []string) (pgResult, bool) {
	m := selectFromTable.FindStringSubmatch(sql)
	if m == nil {
		return pgResult{}, false
	}
	rest := strings.TrimSpace(m[3])
	alias := strings.ToLower(m[2])
	if isClauseKeyword(alias) {
		rest = strings.TrimSpace(m[2] + " " + rest)
	}
	if strings.HasPrefix(rest, ",") || regexp.MustCompile(`(?i)\bjoin\b`).MatchString(rest) {
		return pgResult{}, false
	}
	pgStore.Lock()
	defer pgStore.Unlock()
	table := pgStore.tables[strings.ToLower(m[1])]
	if table == nil {
		return pgResult{}, false
	}
	condition := ""
	if w := whereClause.FindStringSubmatch(rest); w != nil {
		condition = w[1]
	}
	var rows []map[string]string
	for _, row := range table.Rows {
		if matches(row, condition, params) {
			rows = append(rows, row)
		}
	}

	if len(items) == 1 && (items[0] == "*" || strings.HasSuffix(items[0], ".*")) {
		result := pgResult{columns: table.Columns, tag: "SELECT " + strconv.Itoa(len(rows))}
		for _, row := range rows {
			result.rows = append(result.rows, rowValues(row, table.Columns))
		}
		return result, true
	}
	for _, item := range items {
		if _, ok := aggregateValue(item); ok {
			values := make([]string, len(items))
			for i, it := range items {
				if strings.Contains(strings.ToLower(it), "count") {
					values[i] = strconv.Itoa(len(rows))
				} else {
					values[i] = aggregateOver(it, rows)
				}
			}
			return pgResult{columns: columns, rows: [][]string{values}, tag: "SELECT 1"}, true
		}
	}
	result := pgResult{columns: columns, tag: "SELECT " + strconv.Itoa(len(rows))}
	for _, row := range rows {
		values := make([]string, len(items))
		for i, item := range items {
			if column, ok := plainColumn(item); ok {
				values[i] = valueOrNull(row, column)
			} else {
				values[i] = scalarValue(item)
			}
		}
		result.rows = append(result.rows, values)
	}
	return result, true
}

func isClauseKeyword(word string) bool {
	switch word {
	case "where", "order", "group", "limit", "offset", "for", "join", "left", "right", "inner", "cross":
		return true
	}
	return false
}

var aggregateArgument = regexp.MustCompile(`(?i)\b(max|min)\s*\(\s*(?:"?\w+"?\.)?"?(\w+)"?\s*\)`)

func aggregateOver(item string, rows []map[string]string) string {
	m := aggregateArgument.FindStringSubmatch(item)
	if m == nil || len(rows) == 0 {
		if strings.HasPrefix(strings.ToLower(strings.TrimSpace(item)), "coalesce(") {
			return "0"
		}
		return pgNull
	}
	best := ""
	for i, row := range rows {
		v := row[strings.ToLower(m[2])]
		if i == 0 || lessValue(best, v) == strings.EqualFold(m[1], "max") {
			best = v
		}
	}
	return best
}

func lessValue(a, b string) bool {
	x, errA := strconv.ParseFloat(a, 64)
	y, errB := strconv.ParseFloat(b, 64)
	if errA == nil && errB == nil {
		return x < y
	}
	return a < b
}

func rowValues(row map[string]string, columns []string) []string {
	values := make([]string, len(columns))
	for i, column := range columns {
		values[i] = valueOrNull(row, column)
	}
	return values
}

func valueOrNull(row map[string]string, column string) string {
	if v, ok := row[strings.ToLower(column)]; ok {
		return v
	}
	return pgNull
}

var conditionPattern = regexp.MustCompile(`(?is)^\s*\(?\s*(?:"?\w+"?\.)?"?(\w+)"?\s*=\s*(\$\d+|'(?:[^']|'')*'|-?\d+(?:\.\d+)?|true|false)\s*\)?\s*$`)

// matches checks the "column = value" conditions of a WHERE clause, the conditions it does not understand pass.
func matches(row map[string]string, where string, params []string) bool {
	if strings.TrimSpace(where) == "" {
		return true
	}
	for _, condition := range splitTopLevelKeyword(where, "AND") {
		m := conditionPattern.FindStringSubmatch(condition)
		if m == nil {
			continue
		}
		if !sameValue(row[strings.ToLower(m[1])], sqlValue(m[2], params)) {
			return false
		}
	}
	return true
}

func sameValue(a, b string) bool {
	if a == b {
		return true
	}
	return normalizeBool(a) != "" && normalizeBool(a) == normalizeBool(b)
}

func normalizeBool(v string) string {
	switch strings.ToLower(v) {
	case "t", "true", "1":
		return "t"
	case "f", "false", "0":
		return "f"
	}
	return ""
}

var paramPattern = regexp.MustCompile(`^\$(\d+)$`)

// sqlValue turns a VALUES or SET expression into the text value of a column.
func sqlValue(expr string, params []string) string {
	expr = strings.TrimSpace(expr)
	if m := paramPattern.FindStringSubmatch(expr); m != nil {
		n, _ := strconv.Atoi(m[1])
		if n >= 1 && n <= len(params) {
			return params[n-1]
		}
		return pgNull
	}
	switch lower := strings.ToLower(expr); {
	case lower == "null":
		return pgNull
	case lower == "true":
		return "t"
	case lower == "false":
		return "f"
	case strings.HasPrefix(expr, "'") && strings.HasSuffix(expr, "'") && len(expr) >= 2:
		return strings.ReplaceAll(expr[1:len(expr)-1], "''", "'")
	}
	return scalarValue(expr)
}

func plainColumn(item string) (string, bool) {
	expr := strings.TrimSpace(aliasPattern.ReplaceAllString(item, ""))
	if m := identPattern.FindStringSubmatch(expr); m != nil {
		if m[2] != "" {
			return strings.ToLower(m[2]), true
		}
		return strings.ToLower(m[1]), true
	}
	return "", false
}

func unquote(identifier string) string {
	return strings.ToLower(strings.Trim(strings.TrimSpace(identifier), `"`))
}

// splitTopLevel splits on a separator outside parentheses and quotes.
func splitTopLevel(s string, sep byte) []string {
	var parts []string
	depth, start := 0, 0
	inSingle, inDouble := false, false
	for i := 0; i < len(s); i++ {
		c := s[i]
		switch {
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
		case c == '(':
			depth++
		case c == ')':
			depth--
		case c == sep && depth == 0:
			parts = append(parts, s[start:i])
			start = i + 1
		}
	}
	return append(parts, s[start:])
}

func splitTopLevelKeyword(s, keyword string) []string {
	upper := strings.ToUpper(s)
	var parts []string
	depth, start := 0, 0
	inSingle := false
	for i := 0; i < len(s); i++ {
		c := s[i]
		switch {
		case inSingle:
			if c == '\'' {
				inSingle = false
			}
		case c == '\'':
			inSingle = true
		case c == '(':
			depth++
		case c == ')':
			depth--
		case depth == 0 && isKeywordAt(upper, i, keyword):
			parts = append(parts, s[start:i])
			start = i + len(keyword)
			i += len(keyword) - 1
		}
	}
	return append(parts, s[start:])
}
