package relay

import (
	"bufio"
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"errors"
	"io"
	"math/big"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestOuterTLSConfigPinsServerPolicy(t *testing.T) {
	cert := testServerCertificate(t)
	config := OuterTLSConfig(cert)
	if config == nil {
		t.Fatal("OuterTLSConfig() returned nil")
	}
	if config.MinVersion != tls.VersionTLS12 {
		t.Fatalf("MinVersion = %x, want TLS 1.2", config.MinVersion)
	}
	if len(config.Certificates) != 1 {
		t.Fatalf("Certificates = %d, want 1", len(config.Certificates))
	}
	if got := config.NextProtos; len(got) != 1 || got[0] != "http/1.1" {
		t.Fatalf("NextProtos = %v, want [http/1.1]", got)
	}
	if config.ClientAuth != tls.NoClientCert {
		t.Fatalf("ClientAuth = %v, want NoClientCert", config.ClientAuth)
	}
	if config.Rand != nil {
		t.Fatal("Rand must remain nil so crypto/tls uses crypto/rand")
	}
	if len(config.CipherSuites) != 0 {
		t.Fatalf("CipherSuites = %v, want Go secure defaults", config.CipherSuites)
	}
	if config.WrapSession != nil || config.UnwrapSession != nil {
		t.Fatal("custom session TLS hooks must remain disabled")
	}
}

func TestServerRejectsTLS11BeforeCredentialVerification(t *testing.T) {
	fixture := newServerFixture(t)
	client, serverDone := fixture.start(t)
	clientConfig := fixture.clientTLSConfig()
	clientConfig.MaxVersion = tls.VersionTLS11
	clientConfig.MinVersion = tls.VersionTLS11

	if err := tls.Client(client, clientConfig).Handshake(); err == nil {
		t.Fatal("TLS 1.1 handshake unexpectedly succeeded")
	}
	if err := <-serverDone; !errors.Is(err, errServerTLS) {
		t.Fatalf("ServeConn() error = %v, want TLS rejection", err)
	}
	if fixture.verifier.calls != 0 || fixture.admission.calls != 0 || fixture.dialer.calls != 0 {
		t.Fatalf("pre-TLS dependencies called: verify=%d admit=%d dial=%d", fixture.verifier.calls, fixture.admission.calls, fixture.dialer.calls)
	}
}

func TestServerRejectsMissingOrWrongALPNBeforeCONNECT(t *testing.T) {
	for _, protocols := range [][]string{nil, {"h2"}, {"ws024/1"}} {
		t.Run(strings.Join(protocols, ","), func(t *testing.T) {
			fixture := newServerFixture(t)
			client, serverDone := fixture.start(t)
			clientConfig := fixture.clientTLSConfig()
			clientConfig.NextProtos = protocols
			tlsClient := tls.Client(client, clientConfig)
			_ = tlsClient.SetDeadline(time.Now().Add(time.Second))
			if err := tlsClient.Handshake(); err != nil && len(protocols) == 0 {
				t.Fatalf("missing-ALPN client handshake error = %v", err)
			}
			_ = tlsClient.Close()

			if err := <-serverDone; !errors.Is(err, errServerALPN) && !errors.Is(err, errServerTLS) {
				t.Fatalf("ServeConn() error = %v, want ALPN/TLS rejection", err)
			}
			if fixture.verifier.calls != 0 || fixture.admission.calls != 0 || fixture.dialer.calls != 0 {
				t.Fatalf("post-handshake dependencies called: verify=%d admit=%d dial=%d", fixture.verifier.calls, fixture.admission.calls, fixture.dialer.calls)
			}
		})
	}
}

func TestServerSuccessfulSessionDoesNotWaitForTLSCloseNotify(t *testing.T) {
	fixture := newServerFixture(t)
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q, want 200", got)
	}
	select {
	case err := <-serverDone:
		if err != nil {
			t.Fatalf("ServeConn() error = %v", err)
		}
	case <-time.After(500 * time.Millisecond):
		t.Fatal("ServeConn() waited for TLS close_notify instead of closing the raw TCP connection")
	}
}

func TestServerReplacesHeaderDeadlineWithAbsoluteSessionDeadline(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.server.pumpLimits.MaxSessionDuration = 5 * time.Second
	fixture.verifier.onVerify = func() {
		fixture.verifier.deadlineMatches = fixture.raw != nil && fixture.raw.lastDeadline().Equal(fixture.verifier.deadline)
	}
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q, want 200", got)
	}
	if err := <-serverDone; err != nil {
		t.Fatalf("ServeConn() error = %v", err)
	}
	if !fixture.verifier.deadlineMatches || fixture.verifier.deadline.IsZero() {
		t.Fatal("CONNECT header deadline was not replaced by the absolute session deadline")
	}
}

func TestServerSuccessfulSessionUsesStrictOrderAndBufferedBytes(t *testing.T) {
	fixture := newServerFixture(t)
	opaque := []byte("\x16\x03\x03opaque-inner-tls")
	fixture.pump = func(
		ctx context.Context,
		downstream net.Conn,
		downstreamReader io.Reader,
		upstream net.Conn,
		limits PumpLimits,
	) (PumpResult, error) {
		fixture.sequence.add("pump")
		got := make([]byte, len(opaque))
		if _, err := io.ReadFull(downstreamReader, got); err != nil {
			return PumpResult{}, err
		}
		if string(got) != string(opaque) {
			return PumpResult{}, errors.New("buffered bytes mismatch")
		}
		return PumpResult{DownstreamToUpstreamBytes: int64(len(got)), UpstreamToDownstreamBytes: 19}, nil
	}

	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	request := validConnectWithCredential("qa-secret")
	if _, err := tlsClient.Write(append([]byte(request), opaque...)); err != nil {
		t.Fatalf("Write(CONNECT) error = %v", err)
	}
	response := readHeader(t, tlsClient)
	if response != successConnectResponse {
		t.Fatalf("response = %q, want exact 200", response)
	}
	if err := <-serverDone; err != nil {
		t.Fatalf("ServeConn() error = %v", err)
	}

	wantOrder := []string{"verify", "admit", "dial", "pump", "release", "audit"}
	if got := fixture.sequence.snapshot(); !equalStrings(got, wantOrder) {
		t.Fatalf("order = %v, want %v", got, wantOrder)
	}
	if fixture.audit.lastResult != AuditResultSuccess {
		t.Fatalf("audit result = %v, want success", fixture.audit.lastResult)
	}
	if fixture.audit.lastRecord.downstreamBucket != auditBytesOneToFourKiB {
		t.Fatalf("audit downstream bucket = %v", fixture.audit.lastRecord.downstreamBucket)
	}
	if fixture.verifier.lastPeer != netip.MustParseAddr("198.51.100.20") {
		t.Fatalf("peer = %v", fixture.verifier.lastPeer)
	}
	if !fixture.verifier.lastRawCleared() {
		t.Fatal("credential buffer was not cleared after verification")
	}
	if fixture.upstream.closedCount() != 1 {
		t.Fatalf("upstream close count = %d, want 1", fixture.upstream.closedCount())
	}
}

func TestServerAuditDoesNotExposeOpaquePayloadTokenExactSizeOrCertificate(t *testing.T) {
	fixture := newServerFixture(t)
	var auditOutput bytes.Buffer
	audit, err := NewSafeAudit(&auditOutput)
	if err != nil {
		t.Fatalf("NewSafeAudit() error = %v", err)
	}
	fixture.config.AuditRecorder = audit
	token := "qa-token-never-audit"
	canary := "opaque-inner-canary-never-audit"
	opaque := append([]byte("\x16\x03\x03"+canary), bytes.Repeat([]byte{0xa5}, 4_321)...)
	fixture.pump = func(
		ctx context.Context,
		downstream net.Conn,
		downstreamReader io.Reader,
		upstream net.Conn,
		limits PumpLimits,
	) (PumpResult, error) {
		got := make([]byte, len(opaque))
		if _, err := io.ReadFull(downstreamReader, got); err != nil {
			return PumpResult{}, err
		}
		if !bytes.Equal(got, opaque) {
			return PumpResult{}, errors.New("opaque input mismatch")
		}
		return PumpResult{
			DownstreamToUpstreamBytes: int64(len(got)),
			UpstreamToDownstreamBytes: 7_777,
		}, nil
	}
	server, err := newServer(fixture.config, func(
		ctx context.Context,
		downstream net.Conn,
		downstreamReader io.Reader,
		upstream net.Conn,
		limits PumpLimits,
	) (PumpResult, error) {
		return fixture.pump(ctx, downstream, downstreamReader, upstream, limits)
	}, time.Now)
	if err != nil {
		t.Fatalf("newServer() error = %v", err)
	}
	fixture.server = server

	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	request := append([]byte(validConnectWithCredential(token)), opaque...)
	_ = tlsClient.SetDeadline(time.Now().Add(2 * time.Second))
	writeDone := make(chan error, 1)
	go func() {
		_, err := tlsClient.Write(request)
		writeDone <- err
	}()
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q, want exact 200", got)
	}
	if err := <-writeDone; err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	if err := <-serverDone; err != nil {
		t.Fatalf("ServeConn() error = %v", err)
	}

	auditBytes := auditOutput.Bytes()
	for _, forbidden := range [][]byte{
		[]byte(token),
		[]byte(canary),
		[]byte(strconv.Itoa(len(opaque))),
		[]byte(FixedAuthority),
		[]byte("Authorization"),
		[]byte("POST "),
		[]byte("Content-Type"),
		fixture.serverCert.Certificate[0],
	} {
		if len(forbidden) != 0 && bytes.Contains(auditBytes, forbidden) {
			t.Fatalf("audit exposed forbidden material")
		}
	}
	if !bytes.Contains(auditBytes, []byte(`"result":"success"`)) {
		t.Fatalf("audit result is not the closed success token: %s", auditBytes)
	}
}

func TestServerRejectsMalformedCONNECTWithGenericEmptyResponse(t *testing.T) {
	fixture := newServerFixture(t)
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	secret := "must-not-reflect-this-secret"
	malformed := "CONNECT attacker.example:443 HTTP/1.1\r\nAuthorization: Bearer " + secret + "\r\n\r\n"
	if _, err := io.WriteString(tlsClient, malformed); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	response := readHeader(t, tlsClient)
	assertGenericEmptyResponse(t, response, "400 Bad Request", secret, "attacker.example")
	if err := <-serverDone; !errors.Is(err, errServerProtocol) {
		t.Fatalf("ServeConn() error = %v, want protocol rejection", err)
	}
	if fixture.verifier.calls != 0 || fixture.admission.calls != 0 || fixture.dialer.calls != 0 {
		t.Fatalf("dependencies called after parser rejection: verify=%d admit=%d dial=%d", fixture.verifier.calls, fixture.admission.calls, fixture.dialer.calls)
	}
	if fixture.audit.lastResult != AuditResultProtocolRejected {
		t.Fatalf("audit result = %v", fixture.audit.lastResult)
	}
}

func TestServerCredentialRejectionStopsBeforeAdmissionAndClearsToken(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.verifier.err = ErrCredentialRejected
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	secret := "wrong-secret-token"
	if _, err := io.WriteString(tlsClient, validConnectWithCredential(secret)); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	response := readHeader(t, tlsClient)
	assertGenericEmptyResponse(t, response, "401 Unauthorized", secret, FixedAuthority)
	if err := <-serverDone; !errors.Is(err, errServerCredential) {
		t.Fatalf("ServeConn() error = %v, want credential rejection", err)
	}
	if fixture.admission.calls != 0 || fixture.dialer.calls != 0 {
		t.Fatalf("later stages called: admit=%d dial=%d", fixture.admission.calls, fixture.dialer.calls)
	}
	if !fixture.verifier.lastRawCleared() {
		t.Fatal("rejected credential buffer was not cleared")
	}
	if fixture.audit.lastResult != AuditResultCredentialRejected {
		t.Fatalf("audit result = %v", fixture.audit.lastResult)
	}
}

func TestServerAdmissionRejectionStopsBeforeDial(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.admission.err = ErrAdmissionRejected
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	response := readHeader(t, tlsClient)
	assertGenericEmptyResponse(t, response, "429 Too Many Requests")
	if err := <-serverDone; !errors.Is(err, errServerAdmission) {
		t.Fatalf("ServeConn() error = %v, want admission rejection", err)
	}
	if fixture.dialer.calls != 0 || fixture.admission.releases != 0 {
		t.Fatalf("dial/releases = %d/%d, want 0/0", fixture.dialer.calls, fixture.admission.releases)
	}
	if fixture.audit.lastResult != AuditResultAdmissionRejected {
		t.Fatalf("audit result = %v", fixture.audit.lastResult)
	}
}

func TestServerUpstreamFailureReleasesAdmissionAndReturnsGeneric502(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.dialer.err = errUpstreamDial
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	response := readHeader(t, tlsClient)
	assertGenericEmptyResponse(t, response, "502 Bad Gateway", FixedAuthority)
	if err := <-serverDone; !errors.Is(err, errServerUpstream) {
		t.Fatalf("ServeConn() error = %v, want upstream rejection", err)
	}
	if fixture.admission.releases != 1 {
		t.Fatalf("release count = %d, want 1", fixture.admission.releases)
	}
	if fixture.audit.lastResult != AuditResultUpstreamUnavailable {
		t.Fatalf("audit result = %v", fixture.audit.lastResult)
	}
}

func TestServerPumpFailureAfter200AuditsButWritesNoSecondHTTPResponse(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.pump = func(context.Context, net.Conn, io.Reader, net.Conn, PumpLimits) (PumpResult, error) {
		fixture.sequence.add("pump")
		return PumpResult{DownstreamToUpstreamBytes: 10}, errPumpByteLimit
	}
	client, serverDone := fixture.start(t)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q, want 200", got)
	}
	if err := <-serverDone; !errors.Is(err, errServerPump) {
		t.Fatalf("ServeConn() error = %v, want pump failure", err)
	}
	_ = tlsClient.SetReadDeadline(time.Now().Add(100 * time.Millisecond))
	rest, _ := io.ReadAll(tlsClient)
	if strings.Contains(string(rest), "HTTP/") {
		t.Fatalf("server wrote a second HTTP response after tunnel establishment: %q", rest)
	}
	if fixture.audit.lastResult != AuditResultPumpByteLimit {
		t.Fatalf("audit result = %v, want byte limit", fixture.audit.lastResult)
	}
	if fixture.admission.releases != 1 {
		t.Fatalf("release count = %d, want 1", fixture.admission.releases)
	}
}

func TestNewServerDeepCopiesOuterTLSPolicy(t *testing.T) {
	fixture := newServerFixture(t)
	certificate := cloneTestCertificate(fixture.serverCert)
	original := OuterTLSConfig(certificate)
	config := fixture.config
	config.TLSConfig = original

	server, err := NewServer(config)
	if err != nil {
		t.Fatalf("NewServer() error = %v", err)
	}
	wantDER := server.tlsConfig.Certificates[0].Certificate[0][0]
	original.NextProtos[0] = "h2"
	original.Certificates[0].Certificate[0][0] ^= 0xff
	original.Certificates = nil

	if got := server.tlsConfig.NextProtos; len(got) != 1 || got[0] != "http/1.1" {
		t.Fatalf("server NextProtos mutated through caller config: %v", got)
	}
	if got := server.tlsConfig.Certificates[0].Certificate[0][0]; got != wantDER {
		t.Fatalf("server certificate DER mutated through caller config: got=%d want=%d", got, wantDER)
	}
}

func TestWithServerConfigIsolatesTLSMutations(t *testing.T) {
	fixture := newServerFixture(t)
	base := fixture.config

	withKeyLog := withServerConfig(base, func(c *ServerConfig) {
		c.TLSConfig.KeyLogWriter = io.Discard
	})
	withMaxVersion := withServerConfig(base, func(c *ServerConfig) {
		c.TLSConfig.MaxVersion = tls.VersionTLS13
	})

	if base.TLSConfig.KeyLogWriter != nil || base.TLSConfig.MaxVersion != 0 {
		t.Fatal("withServerConfig mutated the base TLS config")
	}
	if withKeyLog.TLSConfig == base.TLSConfig || withMaxVersion.TLSConfig == base.TLSConfig {
		t.Fatal("withServerConfig retained the base TLS config pointer")
	}
	if withKeyLog.TLSConfig.MaxVersion != 0 {
		t.Fatal("TLS mutation leaked from a sibling case into key-log config")
	}
	if withMaxVersion.TLSConfig.KeyLogWriter != nil {
		t.Fatal("TLS mutation leaked from a sibling case into max-version config")
	}
}

func TestNewServerRejectsCustomSessionTLSHooks(t *testing.T) {
	fixture := newServerFixture(t)
	valid := fixture.config
	cases := []ServerConfig{
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.WrapSession = func(tls.ConnectionState, *tls.SessionState) ([]byte, error) {
				return []byte("plaintext-session-state"), nil
			}
		}),
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.UnwrapSession = func([]byte, tls.ConnectionState) (*tls.SessionState, error) {
				return nil, nil
			}
		}),
	}
	for i, config := range cases {
		server, err := NewServer(config)
		if server != nil || !errors.Is(err, ErrServerConfiguration) {
			t.Fatalf("case %d: NewServer() = (%v, %v), want custom session TLS hook rejection", i, server, err)
		}
	}
}

func TestNewServerRejectsCustomCryptographicTLSPolicy(t *testing.T) {
	fixture := newServerFixture(t)
	valid := fixture.config
	cases := []ServerConfig{
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.Rand = bytes.NewReader(make([]byte, 4096))
		}),
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.CipherSuites = []uint16{tls.TLS_RSA_WITH_AES_128_GCM_SHA256}
		}),
	}
	for i, config := range cases {
		server, err := NewServer(config)
		if server != nil || !errors.Is(err, ErrServerConfiguration) {
			t.Fatalf("case %d: NewServer() = (%v, %v), want custom cryptographic TLS policy rejection", i, server, err)
		}
	}
}

func TestNewServerRejectsAlternateCertificateMap(t *testing.T) {
	fixture := newServerFixture(t)
	config := fixture.config
	alternate := cloneTestCertificate(fixture.serverCert)
	config.TLSConfig.NameToCertificate = map[string]*tls.Certificate{
		"relay.test": &alternate,
	}

	server, err := NewServer(config)
	if server != nil || !errors.Is(err, ErrServerConfiguration) {
		t.Fatalf("NewServer() = (%v, %v), want alternate certificate map rejection", server, err)
	}
}

func TestNewServerRejectsDynamicOuterTLSOverrides(t *testing.T) {
	fixture := newServerFixture(t)
	valid := fixture.config
	cases := []ServerConfig{
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.GetConfigForClient = func(*tls.ClientHelloInfo) (*tls.Config, error) {
				return &tls.Config{MinVersion: tls.VersionTLS10}, nil
			}
		}),
		withServerConfig(valid, func(c *ServerConfig) {
			c.TLSConfig.GetCertificate = func(*tls.ClientHelloInfo) (*tls.Certificate, error) {
				return &tls.Certificate{}, nil
			}
		}),
	}
	for i, config := range cases {
		server, err := NewServer(config)
		if server != nil || !errors.Is(err, ErrServerConfiguration) {
			t.Fatalf("case %d: NewServer() = (%v, %v), want dynamic TLS override rejection", i, server, err)
		}
	}
}

func TestNewServerRejectsNilDependenciesAndUnsafeTimeouts(t *testing.T) {
	fixture := newServerFixture(t)
	valid := fixture.config
	cases := []ServerConfig{
		{},
		withServerConfig(valid, func(c *ServerConfig) { c.TLSConfig = nil }),
		withServerConfig(valid, func(c *ServerConfig) { c.CredentialVerifier = nil }),
		withServerConfig(valid, func(c *ServerConfig) { c.AdmissionController = nil }),
		withServerConfig(valid, func(c *ServerConfig) { c.UpstreamDialer = nil }),
		withServerConfig(valid, func(c *ServerConfig) { c.AuditRecorder = nil }),
		withServerConfig(valid, func(c *ServerConfig) { c.HandshakeTimeout = 0 }),
		withServerConfig(valid, func(c *ServerConfig) { c.HandshakeTimeout = 11 * time.Second }),
		withServerConfig(valid, func(c *ServerConfig) { c.ConnectHeaderTimeout = 11 * time.Second }),
		withServerConfig(valid, func(c *ServerConfig) { c.UpstreamConnectTimeout = 11 * time.Second }),
		withServerConfig(valid, func(c *ServerConfig) { c.PumpLimits.MaxBytesPerDirection = maxPumpBytesPerDirection + 1 }),
		withServerConfig(valid, func(c *ServerConfig) { c.TLSConfig = OuterTLSConfig(tls.Certificate{}) }),
		withServerConfig(valid, func(c *ServerConfig) { c.TLSConfig.MaxVersion = tls.VersionTLS11 }),
		withServerConfig(valid, func(c *ServerConfig) { c.TLSConfig.KeyLogWriter = io.Discard }),
	}
	for i, config := range cases {
		server, err := NewServer(config)
		if server != nil || !errors.Is(err, ErrServerConfiguration) {
			t.Fatalf("case %d: NewServer() = (%v, %v), want generic config rejection", i, server, err)
		}
	}
}

func TestServeConnRejectsNilOrInvalidPeerBeforeTLS(t *testing.T) {
	fixture := newServerFixture(t)
	if err := fixture.server.ServeConn(context.Background(), nil); !errors.Is(err, errServerConnection) {
		t.Fatalf("ServeConn(nil) error = %v", err)
	}
	client, server := net.Pipe()
	defer client.Close()
	if err := fixture.server.ServeConn(context.Background(), server); !errors.Is(err, errServerConnection) {
		t.Fatalf("ServeConn(pipe) error = %v", err)
	}
}

func TestOnceCloseConnDelegatesCloseWrite(t *testing.T) {
	inner := &serverTestConn{remote: &net.TCPAddr{IP: net.ParseIP("127.0.0.1"), Port: 443}}
	wrapped := &onceCloseConn{Conn: inner}
	cw, ok := any(wrapped).(closeWriter)
	if !ok {
		t.Fatal("*onceCloseConn must implement closeWriter")
	}
	if err := cw.CloseWrite(); err != nil {
		t.Fatalf("CloseWrite() error = %v, want nil", err)
	}

	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()
	pipeWrapped := &onceCloseConn{Conn: c1}
	if err := pipeWrapped.CloseWrite(); !errors.Is(err, errPumpIO) {
		t.Fatalf("CloseWrite() on non-closeWriter = %v, want errPumpIO", err)
	}
}

func TestServerHalfCloseDeliversBothDirectionsCleanly(t *testing.T) {
	cases := []struct {
		name           string
		clientFirst    bool
		clientSize     int
		upstreamSize   int
		pipelineClient bool
	}{
		{"client_eof_first_small", true, 37, 53, false},
		{"upstream_eof_first_small", false, 41, 61, false},
		{"client_eof_first_empty_upstream", true, 128, 0, false},
		{"upstream_eof_first_empty_client", false, 0, 128, false},
		{"client_eof_first_pipelined_large", true, 24576, 16384, true},
		{"upstream_eof_first_large", false, 16384, 24576, false},
	}

	for caseIdx, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			clientPayload := deterministicBytes(tc.clientSize, byte(caseIdx+1))
			upstreamPayload := deterministicBytes(tc.upstreamSize, byte(caseIdx+101))

			serverLn, err := net.Listen("tcp", "127.0.0.1:0")
			if err != nil {
				t.Fatalf("Listen(server) error = %v", err)
			}
			defer serverLn.Close()

			upstreamLn, err := net.Listen("tcp", "127.0.0.1:0")
			if err != nil {
				t.Fatalf("Listen(upstream) error = %v", err)
			}
			defer upstreamLn.Close()

			fixture := newServerFixture(t)
			fixture.config.UpstreamDialer = funcFixedDialer(func(ctx context.Context) (net.Conn, netip.Addr, error) {
				var dialer net.Dialer
				conn, dialErr := dialer.DialContext(ctx, "tcp", upstreamLn.Addr().String())
				if dialErr != nil {
					return nil, netip.Addr{}, dialErr
				}
				return conn, netip.MustParseAddr("127.0.0.1"), nil
			})
			fixture.config.PumpLimits = PumpLimits{
				IdleTimeout:          2 * time.Second,
				MaxSessionDuration:   5 * time.Second,
				MaxBytesPerDirection: 64 * 1024,
			}
			server, err := NewServer(fixture.config)
			if err != nil {
				t.Fatalf("NewServer() error = %v", err)
			}

			serverDone := make(chan error, 1)
			go func() {
				conn, acceptErr := serverLn.Accept()
				if acceptErr != nil {
					serverDone <- acceptErr
					return
				}
				serverDone <- server.ServeConn(context.Background(), conn)
			}()

			upstreamDone := make(chan error, 1)
			go func() {
				rawUpstream, acceptErr := upstreamLn.Accept()
				if acceptErr != nil {
					upstreamDone <- acceptErr
					return
				}
				defer rawUpstream.Close()
				tcpUpstream, ok := rawUpstream.(*net.TCPConn)
				if !ok {
					upstreamDone <- errors.New("expected *net.TCPConn")
					return
				}
				_ = tcpUpstream.SetDeadline(time.Now().Add(4 * time.Second))

				if tc.clientFirst {
					got, readErr := io.ReadAll(tcpUpstream)
					if readErr != nil {
						upstreamDone <- readErr
						return
					}
					if !bytes.Equal(got, clientPayload) {
						upstreamDone <- errors.New("upstream client payload mismatch")
						return
					}
					if len(upstreamPayload) > 0 {
						if _, writeErr := tcpUpstream.Write(upstreamPayload); writeErr != nil {
							upstreamDone <- writeErr
							return
						}
					}
					upstreamDone <- tcpUpstream.CloseWrite()
					return
				}

				if len(upstreamPayload) > 0 {
					if _, writeErr := tcpUpstream.Write(upstreamPayload); writeErr != nil {
						upstreamDone <- writeErr
						return
					}
				}
				if cwErr := tcpUpstream.CloseWrite(); cwErr != nil {
					upstreamDone <- cwErr
					return
				}
				got, readErr := io.ReadAll(tcpUpstream)
				if readErr != nil {
					upstreamDone <- readErr
					return
				}
				if !bytes.Equal(got, clientPayload) {
					upstreamDone <- errors.New("upstream client payload mismatch")
					return
				}
				upstreamDone <- nil
			}()

			rawClient, err := net.DialTimeout("tcp", serverLn.Addr().String(), 2*time.Second)
			if err != nil {
				t.Fatalf("Dial(server) error = %v", err)
			}
			defer rawClient.Close()

			tlsClient := fixture.handshake(t, rawClient)
			_ = tlsClient.SetDeadline(time.Now().Add(4 * time.Second))

			connectReq := []byte(validConnectWithCredential("qa-secret"))
			if tc.pipelineClient {
				connectReq = append(connectReq, clientPayload...)
			}
			if _, err := tlsClient.Write(connectReq); err != nil {
				t.Fatalf("Write(CONNECT) error = %v", err)
			}

			clientReader := bufio.NewReader(tlsClient)
			var headerBuf strings.Builder
			for {
				line, readErr := clientReader.ReadString('\n')
				if readErr != nil {
					t.Fatalf("ReadString(CONNECT response) error = %v", readErr)
				}
				headerBuf.WriteString(line)
				if strings.HasSuffix(headerBuf.String(), "\r\n\r\n") {
					break
				}
			}
			if got := headerBuf.String(); got != successConnectResponse {
				t.Fatalf("CONNECT response = %q, want 200", got)
			}

			if tc.clientFirst {
				if !tc.pipelineClient && len(clientPayload) > 0 {
					if _, err := tlsClient.Write(clientPayload); err != nil {
						t.Fatalf("Write(clientPayload) error = %v", err)
					}
				}
				if err := tlsClient.CloseWrite(); err != nil {
					t.Fatalf("tlsClient.CloseWrite() error = %v", err)
				}
				gotUpstream, err := io.ReadAll(clientReader)
				if err != nil {
					t.Fatalf("ReadAll(upstreamPayload) error = %v", err)
				}
				if !bytes.Equal(gotUpstream, upstreamPayload) {
					t.Fatalf("upstream payload mismatch: got %d bytes, want %d", len(gotUpstream), len(upstreamPayload))
				}
			} else {
				gotUpstream, err := io.ReadAll(clientReader)
				if err != nil {
					t.Fatalf("ReadAll(upstreamPayload) error = %v", err)
				}
				if !bytes.Equal(gotUpstream, upstreamPayload) {
					t.Fatalf("upstream payload mismatch: got %d bytes, want %d", len(gotUpstream), len(upstreamPayload))
				}
				if len(clientPayload) > 0 {
					if _, err := tlsClient.Write(clientPayload); err != nil {
						t.Fatalf("Write(clientPayload) error = %v", err)
					}
				}
				if err := tlsClient.CloseWrite(); err != nil {
					t.Fatalf("tlsClient.CloseWrite() error = %v", err)
				}
			}

			select {
			case err := <-upstreamDone:
				if err != nil {
					t.Fatalf("upstream error = %v", err)
				}
			case <-time.After(5 * time.Second):
				t.Fatal("timed out waiting for upstream goroutine")
			}
			select {
			case err := <-serverDone:
				if err != nil {
					t.Fatalf("ServeConn() error = %v, want nil", err)
				}
			case <-time.After(5 * time.Second):
				t.Fatal("timed out waiting for ServeConn goroutine")
			}
			if fixture.audit.lastResult != AuditResultSuccess {
				t.Fatalf("audit result = %v, want AuditResultSuccess", fixture.audit.lastResult)
			}
		})
	}
}

type funcFixedDialer func(context.Context) (net.Conn, netip.Addr, error)

func (f funcFixedDialer) DialContext(ctx context.Context) (net.Conn, netip.Addr, error) {
	return f(ctx)
}

func deterministicBytes(n int, seed byte) []byte {
	out := make([]byte, n)
	for i := range out {
		out[i] = byte((i*31 + int(seed)*17) & 0xff)
	}
	return out
}

type serverFixture struct {
	config     ServerConfig
	server     *Server
	verifier   *recordingVerifier
	admission  *recordingAdmission
	dialer     *recordingFixedDialer
	audit      *recordingAudit
	upstream   *serverTestConn
	sequence   *sequenceRecorder
	pump       PumpFunc
	serverCert tls.Certificate
	raw        *remoteAddrConn
}

func newServerFixture(t *testing.T) *serverFixture {
	t.Helper()
	sequence := &sequenceRecorder{}
	upstream := &serverTestConn{remote: &net.TCPAddr{IP: net.ParseIP("8.8.8.8"), Port: 443}}
	fixture := &serverFixture{
		verifier:   &recordingVerifier{sequence: sequence, grant: CredentialGrant{ID: "qa-id", ExpiresAt: time.Now().Add(time.Hour)}},
		admission:  &recordingAdmission{sequence: sequence},
		dialer:     &recordingFixedDialer{sequence: sequence, conn: upstream, ip: netip.MustParseAddr("8.8.8.8")},
		audit:      &recordingAudit{sequence: sequence},
		upstream:   upstream,
		sequence:   sequence,
		serverCert: testServerCertificate(t),
	}
	fixture.pump = func(context.Context, net.Conn, io.Reader, net.Conn, PumpLimits) (PumpResult, error) {
		fixture.sequence.add("pump")
		return PumpResult{}, nil
	}
	fixture.config = ServerConfig{
		TLSConfig:              OuterTLSConfig(fixture.serverCert),
		CredentialVerifier:     fixture.verifier,
		AdmissionController:    fixture.admission,
		UpstreamDialer:         fixture.dialer,
		AuditRecorder:          fixture.audit,
		PumpLimits:             serverTestPumpLimits(),
		HandshakeTimeout:       time.Second,
		ConnectHeaderTimeout:   time.Second,
		UpstreamConnectTimeout: time.Second,
	}
	server, err := newServer(fixture.config, func(
		ctx context.Context,
		downstream net.Conn,
		downstreamReader io.Reader,
		upstream net.Conn,
		limits PumpLimits,
	) (PumpResult, error) {
		return fixture.pump(ctx, downstream, downstreamReader, upstream, limits)
	}, time.Now)
	if err != nil {
		t.Fatalf("newServer() error = %v", err)
	}
	fixture.server = server
	return fixture
}

func (fixture *serverFixture) start(t *testing.T) (net.Conn, <-chan error) {
	t.Helper()
	return fixture.startWithContext(t, context.Background())
}

func (fixture *serverFixture) startWithContext(t *testing.T, ctx context.Context) (net.Conn, <-chan error) {
	t.Helper()
	client, rawServer := net.Pipe()
	serverConn := &remoteAddrConn{
		Conn:   rawServer,
		remote: &net.TCPAddr{IP: net.ParseIP("198.51.100.20"), Port: 43123},
	}
	fixture.raw = serverConn
	done := make(chan error, 1)
	go func() {
		done <- fixture.server.ServeConn(ctx, serverConn)
	}()
	return client, done
}

func (fixture *serverFixture) clientTLSConfig() *tls.Config {
	return &tls.Config{
		InsecureSkipVerify: true, // synthetic certificate, verified only inside this unit test.
		ServerName:         "relay.test",
		MinVersion:         tls.VersionTLS12,
		NextProtos:         []string{"http/1.1"},
	}
}

func (fixture *serverFixture) handshake(t *testing.T, conn net.Conn) *tls.Conn {
	t.Helper()
	client := tls.Client(conn, fixture.clientTLSConfig())
	_ = client.SetDeadline(time.Now().Add(time.Second))
	if err := client.Handshake(); err != nil {
		t.Fatalf("Handshake() error = %v", err)
	}
	_ = client.SetDeadline(time.Time{})
	return client
}

type remoteAddrConn struct {
	net.Conn
	remote   net.Addr
	mu       sync.Mutex
	deadline time.Time
}

func (c *remoteAddrConn) RemoteAddr() net.Addr { return c.remote }
func (c *remoteAddrConn) SetDeadline(deadline time.Time) error {
	c.mu.Lock()
	c.deadline = deadline
	c.mu.Unlock()
	return c.Conn.SetDeadline(deadline)
}
func (c *remoteAddrConn) lastDeadline() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.deadline
}

type recordingVerifier struct {
	sequence        *sequenceRecorder
	grant           CredentialGrant
	err             error
	calls           int
	lastRaw         []byte
	lastPeer        netip.Addr
	onVerify        func()
	deadlineMatches bool
	deadline        time.Time
}

func (v *recordingVerifier) Verify(ctx context.Context, raw []byte, peer netip.Addr) (CredentialGrant, error) {
	v.deadline, _ = ctx.Deadline()
	v.calls++
	v.sequence.add("verify")
	v.lastRaw = raw
	v.lastPeer = peer
	if v.onVerify != nil {
		v.onVerify()
	}
	return v.grant, v.err
}

func (v *recordingVerifier) lastRawCleared() bool {
	if len(v.lastRaw) == 0 {
		return false
	}
	for _, b := range v.lastRaw {
		if b != 0 {
			return false
		}
	}
	return true
}

type recordingAdmission struct {
	sequence *sequenceRecorder
	err      error
	calls    int
	releases int
}

func (a *recordingAdmission) Admit(context.Context, string, netip.Addr) (func(), error) {
	a.calls++
	a.sequence.add("admit")
	if a.err != nil {
		return nil, a.err
	}
	var once sync.Once
	return func() {
		once.Do(func() {
			a.releases++
			a.sequence.add("release")
		})
	}, nil
}

type recordingFixedDialer struct {
	sequence *sequenceRecorder
	conn     net.Conn
	ip       netip.Addr
	err      error
	calls    int
}

func (d *recordingFixedDialer) DialContext(context.Context) (net.Conn, netip.Addr, error) {
	d.calls++
	d.sequence.add("dial")
	return d.conn, d.ip, d.err
}

type recordingAudit struct {
	sequence   *sequenceRecorder
	err        error
	calls      int
	lastResult AuditResultCode
	lastRecord AuditRecord
}

func (a *recordingAudit) Record(record AuditRecord) error {
	a.calls++
	a.sequence.add("audit")
	a.lastResult = record.result
	a.lastRecord = record
	return a.err
}

type sequenceRecorder struct {
	mu     sync.Mutex
	values []string
}

func (r *sequenceRecorder) add(value string) {
	r.mu.Lock()
	r.values = append(r.values, value)
	r.mu.Unlock()
}

func (r *sequenceRecorder) snapshot() []string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return append([]string(nil), r.values...)
}

type serverTestConn struct {
	mu         sync.Mutex
	remote     net.Addr
	closeCalls int
}

func (c *serverTestConn) Read([]byte) (int, error)         { return 0, io.EOF }
func (c *serverTestConn) Write(p []byte) (int, error)      { return len(p), nil }
func (c *serverTestConn) Close() error                     { c.mu.Lock(); c.closeCalls++; c.mu.Unlock(); return nil }
func (c *serverTestConn) LocalAddr() net.Addr              { return &net.TCPAddr{} }
func (c *serverTestConn) RemoteAddr() net.Addr             { return c.remote }
func (c *serverTestConn) SetDeadline(time.Time) error      { return nil }
func (c *serverTestConn) SetReadDeadline(time.Time) error  { return nil }
func (c *serverTestConn) SetWriteDeadline(time.Time) error { return nil }
func (c *serverTestConn) CloseWrite() error                { return nil }
func (c *serverTestConn) closedCount() int                 { c.mu.Lock(); defer c.mu.Unlock(); return c.closeCalls }

func validConnectWithCredential(credential string) string {
	return "CONNECT " + FixedAuthority + " HTTP/1.1\r\n" +
		"Host: " + FixedAuthority + "\r\n" +
		"Authorization: Bearer " + credential + "\r\n" +
		"X-WS024-Tunnel-Version: " + TunnelProtocolVersion + "\r\n\r\n"
}

func readHeader(t *testing.T, reader io.Reader) string {
	t.Helper()
	buffered := bufio.NewReader(reader)
	var builder strings.Builder
	for {
		line, err := buffered.ReadString('\n')
		if err != nil {
			t.Fatalf("ReadString() error = %v, partial=%q", err, builder.String())
		}
		builder.WriteString(line)
		if strings.HasSuffix(builder.String(), "\r\n\r\n") {
			return builder.String()
		}
		if builder.Len() > maximumHeaderBytes {
			t.Fatal("response header exceeded bound")
		}
	}
}

func assertGenericEmptyResponse(t *testing.T, response, status string, forbidden ...string) {
	t.Helper()
	if !strings.HasPrefix(response, "HTTP/1.1 "+status+"\r\n") {
		t.Fatalf("response = %q, want status %s", response, status)
	}
	if !strings.Contains(response, "Content-Length: 0\r\n") || !strings.HasSuffix(response, "\r\n\r\n") {
		t.Fatalf("response is not an empty bounded response: %q", response)
	}
	for _, value := range forbidden {
		if value != "" && strings.Contains(response, value) {
			t.Fatalf("response reflects forbidden input %q: %q", value, response)
		}
	}
}

func withServerConfig(base ServerConfig, mutate func(*ServerConfig)) ServerConfig {
	copy := base
	if base.TLSConfig != nil {
		copy.TLSConfig = base.TLSConfig.Clone()
	}
	mutate(&copy)
	return copy
}

func serverTestPumpLimits() PumpLimits {
	return PumpLimits{
		IdleTimeout:          100 * time.Millisecond,
		MaxSessionDuration:   time.Second,
		MaxBytesPerDirection: 64 * 1024,
	}
}

var (
	testCertificateOnce sync.Once
	testCertificate     tls.Certificate
	testCertificateErr  error
)

func testServerCertificate(t *testing.T) tls.Certificate {
	t.Helper()
	testCertificateOnce.Do(func() {
		key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
		if err != nil {
			testCertificateErr = err
			return
		}
		template := &x509.Certificate{
			SerialNumber: big.NewInt(1),
			Subject:      pkix.Name{CommonName: "relay.test"},
			DNSNames:     []string{"relay.test"},
			NotBefore:    time.Now().Add(-time.Hour),
			NotAfter:     time.Now().Add(time.Hour),
			KeyUsage:     x509.KeyUsageDigitalSignature,
			ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		}
		der, err := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
		if err != nil {
			testCertificateErr = err
			return
		}
		testCertificate = tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
	})
	if testCertificateErr != nil {
		t.Fatalf("create certificate: %v", testCertificateErr)
	}
	return testCertificate
}

func cloneTestCertificate(certificate tls.Certificate) tls.Certificate {
	copy := certificate
	copy.Certificate = make([][]byte, len(certificate.Certificate))
	for i := range certificate.Certificate {
		copy.Certificate[i] = append([]byte(nil), certificate.Certificate[i]...)
	}
	copy.OCSPStaple = append([]byte(nil), certificate.OCSPStaple...)
	copy.SignedCertificateTimestamps = make([][]byte, len(certificate.SignedCertificateTimestamps))
	for i := range certificate.SignedCertificateTimestamps {
		copy.SignedCertificateTimestamps[i] = append([]byte(nil), certificate.SignedCertificateTimestamps[i]...)
	}
	return copy
}

func equalStrings(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

func TestServerPreservesAcceptDeadlineThroughHandshakeHeaderAndPump(t *testing.T) {
	fixture := newServerFixture(t)
	fixture.server.pumpLimits.MaxSessionDuration = 5 * time.Second
	acceptedDeadline := time.Now().Add(2 * time.Second)
	ctx, cancel := context.WithDeadline(context.Background(), acceptedDeadline)
	defer cancel()
	fixture.pump = func(ctx context.Context, downstream net.Conn, reader io.Reader, upstream net.Conn, limits PumpLimits) (PumpResult, error) {
		deadline, ok := ctx.Deadline()
		if !ok || !deadline.Equal(acceptedDeadline) {
			return PumpResult{}, errors.New("session deadline restarted before pump")
		}
		return PumpResult{}, nil
	}
	client, done := fixture.startWithContext(t, ctx)
	tlsClient := fixture.handshake(t, client)
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatal(err)
	}
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q", got)
	}
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	if !fixture.verifier.deadline.Equal(acceptedDeadline) || !fixture.raw.lastDeadline().Equal(acceptedDeadline) {
		t.Fatal("credential verification or downstream socket extended the accepted deadline")
	}
}

// A stalled audit must not retain either session socket, admission ticket or
// the caller's active-connection slot after the CONNECT response deadline.
func TestServerResponseDeadlineReleasesResourcesBeforeAudit(t *testing.T) {
	for _, duration := range []time.Duration{100 * time.Millisecond, 250 * time.Millisecond} {
		t.Run(duration.String(), func(t *testing.T) {
			fixture := newServerFixture(t)
			fixture.server.pumpLimits.MaxSessionDuration = duration
			controller := newTestAdmission(t, AdmissionLimits{MaxPerCredential: 1, MaxPerPeer: 1, MaxGlobal: 1}).(*admissionController)
			fixture.server.admissionController = controller
			sink := &blockedAuditSink{entered: make(chan struct{}), release: make(chan struct{})}
			defer close(sink.release)
			audit, err := NewSafeAudit(sink)
			if err != nil {
				t.Fatal(err)
			}
			audit.timeout = 750 * time.Millisecond
			fixture.server.auditRecorder = audit
			clientRaw, serverRaw := net.Pipe()
			defer clientRaw.Close()
			defer serverRaw.Close()
			raw := &remoteAddrConn{Conn: serverRaw, remote: &net.TCPAddr{IP: net.ParseIP("198.51.100.20"), Port: 43123}}
			slot := make(chan struct{}, 1)
			slot <- struct{}{}
			done := make(chan error, 1)
			go func() {
				done <- fixture.server.ServeConnWithRelease(context.Background(), raw, func() { <-slot })
			}()
			client := fixture.handshake(t, clientRaw)
			// net.Pipe cannot complete the response write without a reader.
			if _, err := io.WriteString(client, validConnectWithCredential("synthetic-token")); err != nil {
				t.Fatal(err)
			}
			select {
			case <-sink.entered:
			case <-time.After(2 * time.Second):
				t.Fatal("audit never entered")
			}
			// The audit writer is still blocked. Channel synchronization makes
			// all checks independent of the audit timeout's exact scheduling.
			if fixture.upstream.closedCount() != 1 || controller.snapshot() != (admissionSnapshot{}) || len(slot) != 0 {
				t.Fatal("session resources retained by the audit gate")
			}
			_ = clientRaw.SetReadDeadline(time.Now().Add(time.Second))
			if _, err := clientRaw.Read(make([]byte, 1)); !errors.Is(err, io.EOF) {
				t.Fatalf("downstream was not closed: %v", err)
			}
			release, err := controller.Admit(context.Background(), "qa-id", netip.MustParseAddr("198.51.100.20"))
			if err != nil {
				t.Fatal("admission slot not reusable")
			}
			release()
			select {
			case err := <-done:
				if !errors.Is(err, errServerResponse) || !errors.Is(err, ErrServerAudit) {
					t.Fatalf("response/audit error lost: %v", err)
				}
			case <-time.After(2 * time.Second):
				t.Fatal("audit timeout did not release caller")
			}
			if fixture.upstream.closedCount() != 1 || len(slot) != 0 {
				t.Fatal("session resources released more than once")
			}
		})
	}
}

type typedNilContext struct{ context.Context }

func TestServeConnWithReleaseOwnsAndClosesConnOnInvalidInputs(t *testing.T) {
	fixture := newServerFixture(t)
	tcpAddr := &net.TCPAddr{IP: net.ParseIP("198.51.100.20"), Port: 43123}

	cases := []struct {
		name         string
		server       *Server
		ctx          context.Context
		newConn      func() (net.Conn, *serverTestConn)
		wantCloseCnt int
	}{
		{
			name:   "nil server closes non-nil conn",
			server: nil,
			ctx:    context.Background(),
			newConn: func() (net.Conn, *serverTestConn) {
				c := &serverTestConn{remote: tcpAddr}
				return c, c
			},
			wantCloseCnt: 1,
		},
		{
			name:   "nil context closes non-nil conn",
			server: fixture.server,
			ctx:    nil,
			newConn: func() (net.Conn, *serverTestConn) {
				c := &serverTestConn{remote: tcpAddr}
				return c, c
			},
			wantCloseCnt: 1,
		},
		{
			name:   "typed nil context closes non-nil conn",
			server: fixture.server,
			ctx:    (*typedNilContext)(nil),
			newConn: func() (net.Conn, *serverTestConn) {
				c := &serverTestConn{remote: tcpAddr}
				return c, c
			},
			wantCloseCnt: 1,
		},
		{
			name:   "nil conn releases slot without panic",
			server: fixture.server,
			ctx:    context.Background(),
			newConn: func() (net.Conn, *serverTestConn) {
				return nil, nil
			},
			wantCloseCnt: 0,
		},
		{
			name:   "typed nil conn releases slot without panic",
			server: fixture.server,
			ctx:    context.Background(),
			newConn: func() (net.Conn, *serverTestConn) {
				var c *serverTestConn
				return c, nil
			},
			wantCloseCnt: 0,
		},
		{
			name:   "non-TCP peer closes conn and releases slot",
			server: fixture.server,
			ctx:    context.Background(),
			newConn: func() (net.Conn, *serverTestConn) {
				c := &serverTestConn{remote: testAddr("not-tcp")}
				return c, c
			},
			wantCloseCnt: 1,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			conn, tracker := tc.newConn()
			releaseCalls := 0
			err := tc.server.ServeConnWithRelease(tc.ctx, conn, func() { releaseCalls++ })
			if !errors.Is(err, errServerConnection) {
				t.Fatalf("ServeConnWithRelease() error = %v, want errServerConnection", err)
			}
			if releaseCalls != 1 {
				t.Fatalf("releaseCalls = %d, want 1", releaseCalls)
			}
			if tracker != nil && tracker.closedCount() != tc.wantCloseCnt {
				t.Fatalf("closedCount = %d, want %d", tracker.closedCount(), tc.wantCloseCnt)
			}
		})
	}
}

func TestServerNormalizesSimultaneousPumpSuccessAndContextCancellation(t *testing.T) {
	fixture := newServerFixture(t)
	parentCtx, cancelParent := context.WithCancel(context.Background())
	defer cancelParent()

	fixture.pump = func(
		ctx context.Context,
		downstream net.Conn,
		downstreamReader io.Reader,
		upstream net.Conn,
		limits PumpLimits,
	) (PumpResult, error) {
		cancelParent()
		return PumpResult{DownstreamToUpstreamBytes: 12, UpstreamToDownstreamBytes: 34}, nil
	}

	clientRaw, serverRaw := net.Pipe()
	defer clientRaw.Close()
	defer serverRaw.Close()
	raw := &remoteAddrConn{Conn: serverRaw, remote: &net.TCPAddr{IP: net.ParseIP("198.51.100.20"), Port: 43123}}

	serverDone := make(chan error, 1)
	go func() {
		serverDone <- fixture.server.ServeConn(parentCtx, raw)
	}()

	tlsClient := fixture.handshake(t, clientRaw)
	_ = tlsClient.SetDeadline(time.Now().Add(2 * time.Second))
	if _, err := io.WriteString(tlsClient, validConnectWithCredential("qa-secret")); err != nil {
		t.Fatalf("Write() error = %v", err)
	}
	if got := readHeader(t, tlsClient); got != successConnectResponse {
		t.Fatalf("response = %q, want 200", got)
	}

	select {
	case err := <-serverDone:
		if !errors.Is(err, errServerPump) {
			t.Fatalf("ServeConn() error = %v, want errServerPump on canceled context", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("ServeConn() did not return after simultaneous pump completion and cancellation")
	}
	if fixture.audit.lastResult != AuditResultPumpIOFailure {
		t.Fatalf("audit result = %v, want %v", fixture.audit.lastResult, AuditResultPumpIOFailure)
	}
}
