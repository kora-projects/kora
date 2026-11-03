package main

import (
	"strings"
)

type pgPortal struct {
	sql    string
	params []string
}

// tableExists answers existence checks: true when the statement or its parameters name a created table,
// so migration tools find their history table right after creating it.
func tableExists(sql string, params []string) bool {
	pgStore.Lock()
	defer pgStore.Unlock()
	lower := strings.ToLower(sql)
	for name := range pgStore.tables {
		if strings.Contains(lower, "'"+name+"'") {
			return true
		}
		for _, p := range params {
			if strings.EqualFold(p, name) {
				return true
			}
		}
	}
	return false
}

func boolValue(b bool) string {
	if b {
		return "t"
	}
	return "f"
}

func firstLine(sql string) string {
	sql = strings.TrimSpace(sql)
	if i := strings.IndexByte(sql, '\n'); i >= 0 {
		return sql[:i] + " ..."
	}
	return sql
}
