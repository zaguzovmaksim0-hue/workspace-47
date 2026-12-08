package relay

import (
	"bufio"
	"bytes"
	"errors"
	"io"
)

var (
	errInvalidHeaderLimit = errors.New("invalid header limit")
	errInvalidConnect     = errors.New("invalid connect request")

	crlfBytes                  = []byte("\r\n")
	crlfCRLFBytes              = []byte("\r\n\r\n")
	headerSeparatorBytes       = []byte(": ")
	expectedRequestLineBytes   = []byte("CONNECT " + FixedAuthority + " HTTP/1.1")
	fixedAuthorityBytes        = []byte(FixedAuthority)
	tunnelProtocolVersionBytes = []byte(TunnelProtocolVersion)
	bearerPrefixBytes          = []byte("Bearer ")
	hostHeaderNameBytes        = []byte("host")
	authHeaderNameBytes        = []byte("authorization")
	versionHeaderNameBytes     = []byte("x-ws024-tunnel-version")
)

// ParseFixedCONNECT reads exactly one bounded CONNECT header. It stops after
// the first CRLFCRLF, leaving any bytes already buffered in r for the caller.
func ParseFixedCONNECT(r *bufio.Reader, maxHeaderBytes int64) (ConnectRequest, error) {
	if r == nil || maxHeaderBytes <= 0 || maxHeaderBytes > maximumHeaderBytes {
		return ConnectRequest{}, errInvalidHeaderLimit
	}

	// Pre-allocate the full bounded buffer once so growth never leaves copies
	// of Authorization bytes behind on the heap, and always wipe it on return.
	header := make([]byte, int(maxHeaderBytes))
	return parseFixedCONNECTWithBuffer(r, header)
}

func parseFixedCONNECTWithBuffer(r *bufio.Reader, header []byte) (ConnectRequest, error) {
	defer clear(header)

	n := 0
	for {
		if n == len(header) {
			return ConnectRequest{}, errInvalidConnect
		}
		b, err := r.ReadByte()
		if err != nil {
			return ConnectRequest{}, errInvalidConnect
		}
		header[n] = b
		n++
		if n >= 4 && bytes.Equal(header[n-4:n], crlfCRLFBytes) {
			break
		}
	}

	return parseConnectHeader(header[:n])
}

// terminalRead preserves an error returned together with the final prefetched bytes.
type terminalRead struct{ err error }

func (r terminalRead) Read([]byte) (int, error) { return 0, r.err }

// readOwnedCONNECT reads into caller-owned storage rather than bufio.Reader's
// inaccessible backing array. The parsed prefix is wiped before returning;
// any bytes past the terminator remain available to the opaque tunnel.
func readOwnedCONNECT(r io.Reader, buffer []byte) (ConnectRequest, io.Reader, error) {
	n := 0
	for n < len(buffer) {
		previous := n
		count, readErr := r.Read(buffer[n:])
		n += count
		if end := bytes.Index(buffer[max(0, previous-3):n], crlfCRLFBytes); end >= 0 {
			end += max(0, previous-3) + len(crlfCRLFBytes)
			request, err := parseConnectHeader(buffer[:end])
			clear(buffer[:end])
			if err != nil {
				clear(buffer)
				return ConnectRequest{}, nil, err
			}
			// The reader is not required to repeat an error returned with bytes.
			// Drain the opaque prefix first without converting a failed read into EOF.
			if readErr != nil {
				r = terminalRead{readErr}
			}
			return request, io.MultiReader(bytes.NewReader(buffer[end:n]), r), nil
		}
		if readErr != nil || count == 0 {
			break
		}
	}
	clear(buffer)
	return ConnectRequest{}, nil, errInvalidConnect
}

func parseConnectHeader(header []byte) (ConnectRequest, error) {
	if len(header) < 4 || !bytes.HasSuffix(header, crlfCRLFBytes) {
		return ConnectRequest{}, errInvalidConnect
	}
	for i, b := range header {
		if b == '\r' {
			if i+1 >= len(header) || header[i+1] != '\n' {
				return ConnectRequest{}, errInvalidConnect
			}
			continue
		}
		if b == '\n' {
			if i == 0 || header[i-1] != '\r' {
				return ConnectRequest{}, errInvalidConnect
			}
			continue
		}
		if b < 0x20 || b == 0x7f {
			return ConnectRequest{}, errInvalidConnect
		}
	}

	lines := bytes.Split(header[:len(header)-4], crlfBytes)
	if len(lines) != 4 || !bytes.Equal(lines[0], expectedRequestLineBytes) {
		return ConnectRequest{}, errInvalidConnect
	}

	var seenHost, seenAuth, seenVersion bool
	var rawCredential []byte

	for _, line := range lines[1:] {
		if len(line) == 0 || line[0] == ' ' {
			return ConnectRequest{}, errInvalidConnect
		}
		name, value, ok := bytes.Cut(line, headerSeparatorBytes)
		if !ok || !validHeaderNameBytes(name) {
			return ConnectRequest{}, errInvalidConnect
		}

		switch {
		case equalASCIIFold(name, hostHeaderNameBytes):
			if seenHost || !bytes.Equal(value, fixedAuthorityBytes) {
				return ConnectRequest{}, errInvalidConnect
			}
			seenHost = true
		case equalASCIIFold(name, authHeaderNameBytes):
			if seenAuth || !bytes.HasPrefix(value, bearerPrefixBytes) {
				return ConnectRequest{}, errInvalidConnect
			}
			raw := value[len(bearerPrefixBytes):]
			if !printableASCIIBytes(raw) {
				return ConnectRequest{}, errInvalidConnect
			}
			rawCredential = raw
			seenAuth = true
		case equalASCIIFold(name, versionHeaderNameBytes):
			if seenVersion || !bytes.Equal(value, tunnelProtocolVersionBytes) {
				return ConnectRequest{}, errInvalidConnect
			}
			seenVersion = true
		default:
			return ConnectRequest{}, errInvalidConnect
		}
	}
	if !seenHost || !seenAuth || !seenVersion {
		return ConnectRequest{}, errInvalidConnect
	}
	// Allocate and copy the credential only after every header has validated.
	credential := make([]byte, len(rawCredential))
	copy(credential, rawCredential)
	return ConnectRequest{Credential: credential}, nil
}

func validHeaderNameBytes(s []byte) bool {
	if len(s) == 0 {
		return false
	}
	for _, b := range s {
		if !((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '-') {
			return false
		}
	}
	return true
}

func equalASCIIFold(input []byte, lowerTarget []byte) bool {
	if len(input) != len(lowerTarget) {
		return false
	}
	for i, b := range input {
		if b >= 'A' && b <= 'Z' {
			b += 'a' - 'A'
		}
		if b != lowerTarget[i] {
			return false
		}
	}
	return true
}

func printableASCIIBytes(s []byte) bool {
	if len(s) == 0 {
		return false
	}
	for _, b := range s {
		if b < 0x20 || b > 0x7e {
			return false
		}
	}
	return true
}
