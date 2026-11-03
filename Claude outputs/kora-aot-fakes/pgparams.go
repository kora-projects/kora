package main

import (
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"math"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5/pgproto3"
)

// Drivers send numbers, booleans, timestamps and UUIDs in binary format: the store keeps the text form Postgres
// would return for them.

const (
	oidBool        = 16
	oidBytea       = 17
	oidInt8        = 20
	oidInt2        = 21
	oidInt4        = 23
	oidFloat4      = 700
	oidFloat8      = 701
	oidDate        = 1082
	oidTimestamp   = 1114
	oidTimestamptz = 1184
	oidUUID        = 2950
)

var postgresEpoch = time.Date(2000, 1, 1, 0, 0, 0, 0, time.UTC)

func decodeParams(bind *pgproto3.Bind, oids []uint32) []string {
	params := make([]string, len(bind.Parameters))
	for i, p := range bind.Parameters {
		if p == nil {
			params[i] = pgNull
			continue
		}
		format := int16(0)
		switch len(bind.ParameterFormatCodes) {
		case 0:
		case 1:
			format = bind.ParameterFormatCodes[0]
		default:
			if i < len(bind.ParameterFormatCodes) {
				format = bind.ParameterFormatCodes[i]
			}
		}
		if format == 0 {
			params[i] = string(p)
			continue
		}
		oid := uint32(0)
		if i < len(oids) {
			oid = oids[i]
		}
		params[i] = binaryParam(oid, p)
	}
	return params
}

func binaryParam(oid uint32, p []byte) string {
	switch {
	case oid == oidBool && len(p) == 1:
		return boolValue(p[0] != 0)
	case oid == oidInt2 && len(p) == 2:
		return strconv.Itoa(int(int16(binary.BigEndian.Uint16(p))))
	case oid == oidInt4 && len(p) == 4:
		return strconv.Itoa(int(int32(binary.BigEndian.Uint32(p))))
	case oid == oidInt8 && len(p) == 8:
		return strconv.FormatInt(int64(binary.BigEndian.Uint64(p)), 10)
	case oid == oidFloat4 && len(p) == 4:
		return strconv.FormatFloat(float64(math.Float32frombits(binary.BigEndian.Uint32(p))), 'g', -1, 32)
	case oid == oidFloat8 && len(p) == 8:
		return strconv.FormatFloat(math.Float64frombits(binary.BigEndian.Uint64(p)), 'g', -1, 64)
	case (oid == oidTimestamp || oid == oidTimestamptz) && len(p) == 8:
		t := postgresEpoch.Add(time.Duration(int64(binary.BigEndian.Uint64(p))) * time.Microsecond)
		if oid == oidTimestamptz {
			return t.Format("2006-01-02 15:04:05.999999-07")
		}
		return t.Format("2006-01-02 15:04:05.999999")
	case oid == oidDate && len(p) == 4:
		return postgresEpoch.AddDate(0, 0, int(int32(binary.BigEndian.Uint32(p)))).Format("2006-01-02")
	case oid == oidUUID && len(p) == 16:
		return fmt.Sprintf("%x-%x-%x-%x-%x", p[0:4], p[4:6], p[6:8], p[8:10], p[10:16])
	case oid == oidBytea:
		return `\x` + hex.EncodeToString(p)
	}
	// an unknown type without an OID: integers are the common case of binary parameters
	switch len(p) {
	case 4:
		return strconv.Itoa(int(int32(binary.BigEndian.Uint32(p))))
	case 8:
		return strconv.FormatInt(int64(binary.BigEndian.Uint64(p)), 10)
	}
	return string(p)
}
