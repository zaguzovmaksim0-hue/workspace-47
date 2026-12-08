package relay

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/rand"
	"net/netip"
	"strconv"
	"testing"
	"time"
)

// read can return bytes and a terminal error together, including on the read
// that finishes the CONNECT header. A later read need not repeat that error.
type connectFinalRead struct {
	data          []byte
	chunk         int
	terminal      error
	afterTerminal bool
}

func (r *connectFinalRead) Read(p []byte) (int, error) {
	if len(r.data) == 0 {
		r.afterTerminal = true
		return 0, io.EOF
	}
	n := copy(p[:min(len(p), r.chunk)], r.data)
	r.data = r.data[n:]
	if len(r.data) == 0 {
		return n, r.terminal
	}
	return n, nil
}
func checkOwnedBoundary(t *testing.T, payload []byte, chunk int, terminal error) {
	t.Helper()
	r := &connectFinalRead{data: append([]byte(validConnect), payload...), chunk: chunk, terminal: terminal}
	scratch := make([]byte, maximumHeaderBytes)
	req, tail, err := readOwnedCONNECT(r, scratch)
	if err != nil || string(req.Credential) != "credential-123" {
		t.Fatal("rejected valid CONNECT")
	}
	clear(req.Credential)
	if !bytes.Equal(scratch[:len(validConnect)], make([]byte, len(validConnect))) {
		t.Fatal("retained header in scratch")
	}
	got, err := io.ReadAll(tail)
	if terminal == io.EOF {
		terminal = nil
	}
	if !bytes.Equal(got, payload) || err != terminal || r.afterTerminal {
		t.Fatal("prefetched bytes or their terminal read status changed")
	}
}

func TestFinalConnectReadPreservesOpaqueBytesAndError(t *testing.T) {
	checkOwnedBoundary(t, []byte("receipt"), maximumHeaderBytes, io.ErrUnexpectedEOF)
}

func TestSeededConnectTerminalReadBoundaries(t *testing.T) {
	rng := rand.New(rand.NewSource(10024))
	for range 128 {
		data := make([]byte, rng.Intn(256))
		_, _ = rng.Read(data)
		chunk := 1 + rng.Intn(len(validConnect)+len(data)+1)
		terminal := error(io.EOF)
		if rng.Intn(2) == 1 {
			terminal = io.ErrUnexpectedEOF
		}
		checkOwnedBoundary(t, data, chunk, terminal)
	}
}

func FuzzConnectParser(f *testing.F) {
	f.Add([]byte("receipt"), uint16(511), true)
	f.Add([]byte{}, uint16(1), false)
	f.Fuzz(func(t *testing.T, data []byte, width uint16, stopped bool) {
		data = data[:min(len(data), 1024)]
		terminal := error(io.EOF)
		if stopped {
			terminal = io.ErrUnexpectedEOF
		}
		checkOwnedBoundary(t, data, 1+int(width)%2048, terminal)
	})
}

func credentialSet(n int) []CredentialRecord {
	records := make([]CredentialRecord, n)
	for i := range records {
		id := strconv.Itoa(i)
		records[i] = credentialRecordFor(id, "synthetic-"+id, time.Date(9999, 1, 1, 0, 0, 0, 0, time.UTC), false)
	}
	return records
}

func checkCredentialRecordLimit(t *testing.T, n int) {
	t.Helper()
	v, err := NewCredentialVerifier(credentialSet(n))
	if n == 0 || n > 64 {
		if v != nil || !errors.Is(err, ErrCredentialConfiguration) {
			t.Fatalf("accepted record count %d", n)
		}
	} else if v == nil || err != nil {
		t.Fatalf("rejected supported count %d", n)
	}
}
func TestCredentialRecordLimitAtConstructor(t *testing.T) {
	for _, n := range []int{0, 1, 64, 65} {
		checkCredentialRecordLimit(t, n)
	}
}
func TestSeededCredentialRecordLimits(t *testing.T) {
	rng := rand.New(rand.NewSource(1064))
	for range 128 {
		checkCredentialRecordLimit(t, rng.Intn(129))
	}
}

func FuzzCredentialAuth(f *testing.F) {
	f.Add(uint64(18), uint8(0))
	f.Add(uint64(42), uint8(5))
	f.Fuzz(func(t *testing.T, seed uint64, flags uint8) {
		token := []byte(fmt.Sprintf("synthetic-%016x", seed))
		expected := append([]byte(nil), token...)
		expiry := time.Date(9999, 1, 1, 0, 0, 0, 0, time.UTC)
		expired := flags&1 != 0
		if expired {
			expiry = time.Unix(1, 0)
		}
		revoked := flags&2 != 0
		records := []CredentialRecord{{ID: "chosen", Digest: sha256.Sum256(token), ExpiresAt: expiry, Revoked: revoked},
			credentialRecordFor("other", "different", time.Date(9999, 1, 1, 0, 0, 0, 0, time.UTC), false)}
		if flags&16 != 0 {
			records[0], records[1] = records[1], records[0]
		}
		v, err := NewCredentialVerifier(records)
		if err != nil {
			t.Fatal(err)
		}
		if flags&4 != 0 {
			token[0] = 'X'
			expected[0] = 'X'
		}
		ctx, cancel := context.WithCancel(context.Background())
		defer cancel()
		if flags&8 != 0 {
			cancel()
		}
		grant, err := v.Verify(ctx, token, netip.Addr{})
		if !bytes.Equal(token, expected) {
			t.Fatal("verifier mutated caller input")
		}
		if flags&15 == 0 {
			if err != nil || grant.ID != "chosen" || !grant.ExpiresAt.Equal(expiry) {
				t.Fatal("wrong grant")
			}
		} else if !errors.Is(err, ErrCredentialRejected) || grant != (CredentialGrant{}) {
			t.Fatal("incorrect rejection")
		}
	})
}

func FuzzAuditSanitization(f *testing.F) {
	f.Add(uint8(1), int64(840), int64(0), int64(4097))
	f.Add(uint8(9), int64(80_000_000_000), int64(4194304), int64(3200))
	f.Add(uint8(0), int64(-1), int64(0), int64(0))
	f.Fuzz(func(t *testing.T, code uint8, ns, in, out int64) {
		r, err := NewAuditRecord(AuditResultCode(code), time.Duration(ns), PumpResult{in, out})
		if code < 1 || code > 10 || ns < 0 || in < 0 || in > 4<<20 || out < 0 || out > 4<<20 {
			if !errors.Is(err, errInvalidAuditRecord) || r != (AuditRecord{}) {
				t.Fatal("invalid metrics entered audit")
			}
			return
		}
		wire, err := r.MarshalJSON()
		if err != nil {
			t.Fatal(err)
		}
		var fields map[string]string
		if json.Unmarshal(wire, &fields) != nil || len(fields) != 5 {
			t.Fatal("noncanonical audit record")
		}
		labels := []string{"", "success", "protocol_rejected", "credential_rejected", "admission_rejected", "upstream_unavailable", "pump_idle_timeout", "pump_session_limit", "pump_byte_limit", "pump_io_failure", "internal_failure"}
		limits := []int64{0, 4096, 65536, 1048576, 4194304}
		names := []string{"zero", "1_4kib", "4_64kib", "64kib_1mib", "1_4mib"}
		bucket := func(n int64) string {
			for i, limit := range limits {
				if n <= limit {
					return names[i]
				}
			}
			return ""
		}
		sec := ns / int64(time.Second)
		dur := "ge_60s"
		switch {
		case sec < 1:
			dur = "lt_1s"
		case sec < 10:
			dur = "1_10s"
		case sec < 30:
			dur = "10_30s"
		case sec < 60:
			dur = "30_60s"
		}
		if fields["protocol_version"] != "1" || fields["result"] != labels[code] || fields["duration_bucket"] != dur ||
			fields["downstream_to_upstream_bucket"] != bucket(in) || fields["upstream_to_downstream_bucket"] != bucket(out) {
			t.Fatal("audit emitted fields beyond fixed labels/buckets")
		}
	})
}
