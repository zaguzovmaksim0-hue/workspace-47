package relay

import (
	"bytes"
	"context"
	"errors"
	"math/rand"
	"net/netip"
	"testing"
)

type progressCheckingWriter struct {
	t        *testing.T
	activity <-chan struct{}
	chunk    int
	calls    int
	content  bytes.Buffer
}

func (w *progressCheckingWriter) Write(p []byte) (int, error) {
	w.t.Helper()
	if w.calls > 0 {
		select {
		case <-w.activity:
		default:
			w.t.Fatal("idle monitor received no activity between partial writes")
		}
	}
	w.calls++
	return w.content.Write(p[:min(w.chunk, len(p))])
}

func checkPartialWriteProgress(t *testing.T, data []byte, chunk int) {
	t.Helper()
	activity := make(chan struct{}, 1)
	w := &progressCheckingWriter{t: t, activity: activity, chunk: chunk}
	scratch := make([]byte, len(data)+1)
	n, err := copyPumpDirection(bytes.NewReader(data), w, int64(len(data)), activity, scratch)
	if err != nil || n != int64(len(data)) || !bytes.Equal(w.content.Bytes(), data) {
		t.Fatalf("partial transfer: %d bytes, err=%v", n, err)
	}
	select {
	case <-activity:
	default:
		t.Fatal("final write did not publish activity")
	}
	if !bytes.Equal(scratch, make([]byte, len(scratch))) {
		t.Fatal("transfer retained data in scratch buffer")
	}
}

func TestPumpPartialWriteSignalsProgressBeforeBufferDrains(t *testing.T) {
	checkPartialWriteProgress(t, []byte("ordinary synthetic transfer"), 3)
}

func TestSeededPumpProgressMatchesSuccessfulWrites(t *testing.T) {
	r := rand.New(rand.NewSource(8024))
	for range 128 {
		data := make([]byte, 2+r.Intn(240))
		for i := range data {
			data[i] = byte(r.Intn(256))
		}
		checkPartialWriteProgress(t, data, 1+r.Intn(len(data)))
	}
}

func checkFailedDialOwnership(t *testing.T, address netip.Addr, typedNil, reportError, cancelAtDial bool) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	var socket *fakeConn
	if !typedNil {
		socket = &fakeConn{}
	}
	dial := &fakeTCPDialer{conn: socket}
	if reportError {
		dial.err = errors.New("synthetic transport detail")
	}
	if cancelAtDial {
		dial.afterDial = cancel
	}
	got, ip, err := NewFixedUpstreamDialer(&fakeResolver{addrs: []netip.Addr{address}}, dial).DialContext(ctx)
	if got != nil || ip.IsValid() || (socket != nil && !socket.closed) {
		t.Fatal("failed dial retained ownership of a transport or returned a destination")
	}
	want := errUpstreamDial
	if cancelAtDial && reportError {
		want = context.Canceled
	}
	if !errors.Is(err, want) || dial.calls != 1 {
		t.Fatalf("dial error = %v, want %v; calls = %d", err, want, dial.calls)
	}
}

func TestFailedUpstreamDialClosesSocketAndRejectsTypedNil(t *testing.T) {
	addr := netip.MustParseAddr("8.8.8.8")
	checkFailedDialOwnership(t, addr, false, true, false)
	checkFailedDialOwnership(t, addr, true, false, false)
}

func TestSeededIncompleteDialNeverTransfersOwnership(t *testing.T) {
	r := rand.New(rand.NewSource(2426))
	for range 96 {
		addr := netip.AddrFrom4([4]byte{8, byte(r.Intn(256)), byte(r.Intn(256)), byte(r.Intn(256))})
		typedNil := r.Intn(2) == 1
		reportError := !typedNil || r.Intn(2) == 1
		checkFailedDialOwnership(t, addr, typedNil, reportError, r.Intn(2) == 1)
	}
}
