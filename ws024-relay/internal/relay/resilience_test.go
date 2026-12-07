package relay

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"math/rand"
	"net"
	"net/netip"
	"runtime"
	"strings"
	"sync"
	"testing"
	"time"
)

// Independent grammar oracle: exactly the fixed request and three distinct
// headers; payload after the first terminator is opaque.
func connectOracle(input []byte, limit int) (string, int, bool) {
	end := bytes.Index(input, []byte("\r\n\r\n"))
	if end < 0 || end+4 > limit {
		return "", 0, false
	}
	lines := strings.Split(string(input[:end]), "\r\n")
	if len(lines) != 4 || lines[0] != "CONNECT "+FixedAuthority+" HTTP/1.1" {
		return "", 0, false
	}
	fields := map[string]string{}
	for _, line := range lines[1:] {
		name, value, ok := strings.Cut(line, ": ")
		if !ok {
			return "", 0, false
		}
		for _, c := range name {
			if !(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-') {
				return "", 0, false
			}
		}
		name = strings.ToLower(name)
		if _, exists := fields[name]; exists {
			return "", 0, false
		}
		fields[name] = value
	}
	token, ok := strings.CutPrefix(fields["authorization"], "Bearer ")
	if !ok || token == "" || fields["host"] != FixedAuthority || fields["x-ws024-tunnel-version"] != TunnelProtocolVersion {
		return "", 0, false
	}
	for _, c := range []byte(token) {
		if c < 32 || c > 126 {
			return "", 0, false
		}
	}
	return token, end + 4, true
}

func FuzzParseConnectRequest(f *testing.F) {
	valid := validConnectWithCredential("synthetic-token")
	for _, input := range []string{valid, valid + "\x00\x16", strings.ReplaceAll(valid, "\r\n", "\n"), strings.Replace(valid, "Bearer ", "Basic ", 1), strings.Replace(valid, "synthetic-token", "a\x00b", 1), strings.Replace(valid, "synthetic-token", "a\r\nHost: evil", 1), valid[:len(valid)-1], validConnectWithCredential(strings.Repeat("x", maximumHeaderBytes))} {
		f.Add([]byte(input), uint16(maximumHeaderBytes), uint8(7))
	}
	f.Add([]byte(valid), uint16(len(valid)-1), uint8(1))
	f.Add([]byte(valid), uint16(len(valid)), uint8(1))
	f.Fuzz(func(t *testing.T, input []byte, bound uint16, chunk uint8) {
		limit := int(bound)%maximumHeaderBytes + 1
		if bound > 0 && bound <= maximumHeaderBytes {
			limit = int(bound)
		}
		scratch := bytes.Repeat([]byte{0xa5}, limit)
		r := bufio.NewReaderSize(&resilienceChunkReader{r: bytes.NewReader(input), size: int(chunk) + 1}, 32)
		req, err := parseFixedCONNECTWithBuffer(r, scratch)
		defer clear(req.Credential)
		if !bytes.Equal(scratch, make([]byte, limit)) {
			t.Fatal("scratch not wiped")
		}
		token, end, ok := connectOracle(input, limit)
		if ok != (err == nil) {
			t.Fatal("parser disagrees with fixed grammar")
		}
		if !ok {
			if err != errInvalidConnect || len(req.Credential) != 0 {
				t.Fatal("unsafe rejection")
			}
			return
		}
		if string(req.Credential) != token {
			t.Fatal("credential mismatch")
		}
		rest, readErr := io.ReadAll(r)
		if readErr != nil || !bytes.Equal(rest, input[end:]) {
			t.Fatal("opaque payload changed")
		}
	})
}

// The protocol permits Bearer only. Basic and Proxy-Authorization must never
// become credentials, even when the value contains the valid synthetic token.
func FuzzProxyAuth(f *testing.F) {
	for _, pair := range [][2]string{{"Authorization", "Bearer synthetic-token"}, {"Authorization", "Basic c3ludGhldGljLXRva2Vu"}, {"Proxy-Authorization", "Bearer synthetic-token"}, {"authorization", "Bearer synthetic-token"}, {"Authorization", "Bearer synthetic-token\x00"}, {"Authorization", "Bearer synthetic-token\r\nHost: evil"}, {"Authorization", "Basic !!!"}} {
		f.Add(pair[0], pair[1])
	}
	verifier, err := NewCredentialVerifier([]CredentialRecord{credentialRecordFor("synthetic-id", "synthetic-token", time.Date(9999, 1, 1, 0, 0, 0, 0, time.UTC), false)})
	if err != nil {
		f.Fatal(err)
	}
	f.Fuzz(func(t *testing.T, name, value string) {
		input := []byte("CONNECT " + FixedAuthority + " HTTP/1.1\r\nHost: " + FixedAuthority + "\r\n" + name + ": " + value + "\r\nX-WS024-Tunnel-Version: " + TunnelProtocolVersion + "\r\n\r\n")
		scratch := make([]byte, maximumHeaderBytes)
		req, err := parseFixedCONNECTWithBuffer(bufio.NewReader(bytes.NewReader(input)), scratch)
		token, _, ok := connectOracle(input, maximumHeaderBytes)
		if (err == nil) != ok || !bytes.Equal(scratch, make([]byte, len(scratch))) {
			t.Fatal("parser policy or wipe violation")
		}
		if err != nil {
			if len(req.Credential) != 0 {
				t.Fatal("credential on rejection")
			}
			return
		}
		grant, verifyErr := verifier.Verify(context.Background(), req.Credential, netip.MustParseAddr("192.0.2.1"))
		clear(req.Credential)
		if (verifyErr == nil) != (token == "synthetic-token") {
			t.Fatal("credential policy bypass")
		}
		if verifyErr == nil && grant.ID != "synthetic-id" {
			t.Fatal("wrong grant")
		}
		if verifyErr != nil && (verifyErr != ErrCredentialRejected || grant.ID != "") {
			t.Fatal("unsafe verification rejection")
		}
	})
}

type resilienceChunkReader struct {
	r    io.Reader
	size int
}

func (r *resilienceChunkReader) Read(p []byte) (int, error) {
	if len(p) > r.size {
		p = p[:r.size]
	}
	return r.r.Read(p)
}

type resilienceChunkConn struct {
	*memoryConn
	chunk int
}

func (c *resilienceChunkConn) Write(p []byte) (int, error) {
	if len(p) > c.chunk {
		p = p[:c.chunk]
	}
	return c.memoryConn.Write(p)
}

func TestPumpSeededChunkAccounting(t *testing.T) {
	rng := rand.New(rand.NewSource(24024))
	baseline := runtime.NumGoroutine()
	for i := 0; i < 80; i++ {
		a, b := make([]byte, rng.Intn(4097)), make([]byte, rng.Intn(4097))
		_, _ = rng.Read(a)
		_, _ = rng.Read(b)
		down := &resilienceChunkConn{newMemoryConn(a), 1 + rng.Intn(97)}
		up := &resilienceChunkConn{newMemoryConn(b), 1 + rng.Intn(97)}
		down.reader = &resilienceChunkReader{down.reader, 1 + rng.Intn(127)}
		up.reader = &resilienceChunkReader{up.reader, 1 + rng.Intn(127)}
		result, err := Pump(context.Background(), down, down, up, PumpLimits{time.Second, 2 * time.Second, 4096})
		if err != nil || result != (PumpResult{int64(len(a)), int64(len(b))}) || down.writtenString() != string(b) || up.writtenString() != string(a) {
			t.Fatalf("iteration %d: copy/accounting failed: %v", i, err)
		}
		if down.closeWriteCalls.Load() != 1 || up.closeWriteCalls.Load() != 1 || !down.closed.Load() || !up.closed.Load() {
			t.Fatal("half-close or full-close missing")
		}
	}
	waitFor(t, time.Second, func() bool { return runtime.NumGoroutine() <= baseline+2 })
}

func TestPumpStalledHalfCloseSessionLimit(t *testing.T) {
	baseline := runtime.NumGoroutine()
	for i := 0; i < 4; i++ {
		down := newMemoryConn([]byte("abc"))
		up := newBlockingCloseWriteConn()
		result, err := Pump(context.Background(), down, down, up, PumpLimits{time.Second, 30 * time.Millisecond, 1024})
		if !errors.Is(err, errPumpSessionDuration) || result.DownstreamToUpstreamBytes != 3 || result.UpstreamToDownstreamBytes != 0 || !up.closed.Load() {
			t.Fatalf("stalled half-close: %v %v", result, err)
		}
	}
	waitFor(t, time.Second, func() bool { return runtime.NumGoroutine() <= baseline+2 })
}

func TestServerStalledResponseDeadline(t *testing.T) {
	for _, scenario := range []string{"success", "credential", "admission", "upstream"} {
		t.Run(scenario, func(t *testing.T) {
			fixture := newServerFixture(t)
			fixture.server.connectHeaderTimeout = 100 * time.Millisecond
			switch scenario {
			case "credential":
				fixture.verifier.err = ErrCredentialRejected
			case "admission":
				fixture.admission.err = ErrAdmissionRejected
			case "upstream":
				fixture.dialer.err = errUpstreamDial
			}
			raw, done := fixture.start(t)
			defer raw.Close()
			client := fixture.handshake(t, raw)
			if _, err := io.WriteString(client, validConnectWithCredential("synthetic-token")); err != nil {
				t.Fatal(err)
			}
			// net.Pipe writes block until read; deliberately never read the response.
			select {
			case err := <-done:
				want := map[string]error{"success": errServerResponse, "credential": errServerCredential, "admission": errServerAdmission, "upstream": errServerUpstream}[scenario]
				if !errors.Is(err, want) {
					t.Fatalf("expected %v, got %v", want, err)
				}
				if fixture.audit.calls != 1 || !fixture.verifier.lastRawCleared() {
					t.Fatal("audit or credential wipe missing")
				}
				if (scenario == "success" || scenario == "upstream") && fixture.admission.releases != 1 {
					t.Fatal("admission not released")
				}
			case <-time.After(2 * time.Second):
				t.Fatal("unread response stranded session")
			}
		})
	}
}

func TestServerAuditFailurePreservesPrimaryAndClearsCredential(t *testing.T) {
	for _, rejected := range []bool{false, true} {
		fixture := newServerFixture(t)
		fixture.audit.err = errors.New("synthetic-secret-error")
		if rejected {
			fixture.verifier.err = ErrCredentialRejected
		}
		raw, done := fixture.start(t)
		defer raw.Close()
		client := fixture.handshake(t, raw)
		_ = client.SetDeadline(time.Now().Add(time.Second))
		if _, err := io.WriteString(client, validConnectWithCredential("synthetic-token")); err != nil {
			t.Fatal(err)
		}
		_ = readHeader(t, client)
		err := <-done
		if !errors.Is(err, ErrServerAudit) || errors.Is(err, errServerCredential) != rejected || strings.Contains(err.Error(), "synthetic-") || !fixture.verifier.lastRawCleared() {
			t.Fatal("unsafe audit failure propagation")
		}
		if !rejected && fixture.admission.releases != 1 {
			t.Fatal("admission leaked")
		}
	}
}

func TestConcurrentAuditAndAdmissionDrain(t *testing.T) {
	controller := newTestAdmission(t, AdmissionLimits{MaxPerCredential: 2, MaxPerPeer: 4, MaxGlobal: 4}).(*admissionController)
	var out bytes.Buffer
	audit, err := NewSafeAudit(&out)
	if err != nil {
		t.Fatal(err)
	}
	const workers = 32
	start := make(chan struct{})
	releaseAll := make(chan struct{})
	var arrived, done sync.WaitGroup
	arrived.Add(workers)
	done.Add(workers)
	for i := 0; i < workers; i++ {
		go func(i int) {
			defer done.Done()
			<-start
			release, admitErr := controller.Admit(context.Background(), "synthetic-id", netip.MustParseAddr("192.0.2.1"))
			code := AuditResultAdmissionRejected
			if admitErr == nil {
				code = AuditResultSuccess
			}
			record, e := NewAuditRecord(code, time.Duration(i)*time.Millisecond, PumpResult{int64(i), 0})
			if e != nil {
				t.Error(e)
			} else if e = audit.Record(record); e != nil {
				t.Error(e)
			}
			arrived.Done()
			<-releaseAll
			if release != nil {
				release()
				release()
			}
		}(i)
	}
	close(start)
	arrived.Wait()
	snapshot := controller.snapshot()
	close(releaseAll)
	done.Wait()
	if snapshot.Active != 2 || controller.snapshot() != (admissionSnapshot{}) {
		t.Fatal("capacity or drain invariant failed")
	}
	lines := bytes.Split(bytes.TrimSpace(out.Bytes()), []byte("\n"))
	if len(lines) != workers {
		t.Fatal("audit lines missing")
	}
	successes := 0
	for _, line := range lines {
		var event map[string]string
		if json.Unmarshal(line, &event) != nil || len(event) != 5 || bytes.Contains(line, []byte("synthetic-id")) || bytes.Contains(line, []byte("192.0.2.1")) {
			t.Fatal("unsafe audit event")
		}
		if event["result"] == "success" {
			successes++
		} else if event["result"] != "admission_rejected" {
			t.Fatal("unexpected audit outcome")
		}
	}
	if successes != 2 {
		t.Fatal("wrong audit success count")
	}
}

func resilienceTCPPair(t *testing.T) (*net.TCPConn, *net.TCPConn) {
	t.Helper()
	listener, err := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	client, err := net.DialTCP("tcp4", nil, listener.Addr().(*net.TCPAddr))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = client.Close() })
	_ = listener.SetDeadline(time.Now().Add(time.Second))
	relaySide, err := listener.AcceptTCP()
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = relaySide.Close() })
	return client, relaySide
}

func TestPumpSimultaneousTCPHalfClose(t *testing.T) {
	left, down := resilienceTCPPair(t)
	right, up := resilienceTCPPair(t)
	_ = left.SetDeadline(time.Now().Add(3 * time.Second))
	_ = right.SetDeadline(time.Now().Add(3 * time.Second))
	a, b := bytes.Repeat([]byte{0x5a}, 4096), bytes.Repeat([]byte{0xa5}, 3073)
	type peerResult struct {
		payload []byte
		err     error
	}
	exchange := func(conn *net.TCPConn, data []byte, done chan<- peerResult) {
		if _, err := writeAll(conn, data); err != nil {
			done <- peerResult{err: err}
			return
		}
		if err := conn.CloseWrite(); err != nil {
			done <- peerResult{err: err}
			return
		}
		got, err := io.ReadAll(conn)
		done <- peerResult{got, err}
	}
	l, r := make(chan peerResult, 1), make(chan peerResult, 1)
	go exchange(left, a, l)
	go exchange(right, b, r)
	result, err := Pump(context.Background(), down, down, up, PumpLimits{time.Second, 2 * time.Second, 4096})
	lr, rr := <-l, <-r
	if err != nil || lr.err != nil || rr.err != nil || !bytes.Equal(lr.payload, b) || !bytes.Equal(rr.payload, a) || result != (PumpResult{int64(len(a)), int64(len(b))}) {
		t.Fatalf("TCP half-close failed: %v / %v / %v / %v", result, err, lr.err, rr.err)
	}
}
